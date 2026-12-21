package com.traveler.mes.workorder;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkOrderApiTest extends IntegrationTest {
    LineFixture f;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
    }

    @Test
    void concurrentReleasesOfOneProductGetDistinctUnbrokenSerials() throws Exception {
        List<Long> drafts = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) drafts.add(f.draftWorkOrder(3).get("id").asLong());

        var pool = java.util.concurrent.Executors.newFixedThreadPool(drafts.size());
        try {
            var start = new java.util.concurrent.CyclicBarrier(drafts.size());
            List<java.util.concurrent.Future<Response>> futures = new java.util.ArrayList<>();
            for (long id : drafts) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return post(ENGINEER, "/api/v1/work-orders/" + id + "/release", null);
                }));
            }
            List<String> serials = new java.util.ArrayList<>();
            for (var fu : futures) {
                for (JsonNode u : fu.get(30, java.util.concurrent.TimeUnit.SECONDS).ok().get("units")) {
                    serials.add(u.get("serial").asText());
                }
            }
            // each release takes a contiguous block; together they cover 1..18 exactly once
            assertThat(serials).hasSize(18).doesNotHaveDuplicates();
            assertThat(serials.stream().sorted().toList())
                    .isEqualTo(java.util.stream.IntStream.rangeClosed(1, 18).mapToObj(n -> "SAT-%06d".formatted(n)).toList());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void releaseCreatesSerializedUnitsQueuedAtFirstStep() {
        JsonNode wo = f.releaseWorkOrder(3);

        assertThat(wo.get("wo_number").asText()).isEqualTo("WO-00001");
        assertThat(wo.get("status").asText()).isEqualTo("RELEASED");
        assertThat(wo.get("routing_version").asInt()).isEqualTo(1);
        // one counter per product, no date in the serial
        assertThat(wo.get("units")).extracting(u -> u.get("serial").asText())
                .containsExactly("SAT-000001", "SAT-000002", "SAT-000003");
        assertThat(wo.get("first_serial").asText()).isEqualTo("SAT-000001");
        assertThat(wo.get("last_serial").asText()).isEqualTo("SAT-000003");
        assertThat(wo.get("unit_counts").get("QUEUED").asInt()).isEqualTo(3);
        for (JsonNode u : wo.get("units")) {
            assertThat(u.get("status").asText()).isEqualTo("QUEUED");
            assertThat(u.get("step_seq").asInt()).isEqualTo(1);
            assertThat(u.get("station_code").asText()).isEqualTo("STN-01");
        }
    }

    @Test
    void serialsAndWorkOrderNumbersContinueAcrossWorkOrders() {
        f.releaseWorkOrder(2);
        JsonNode second = f.releaseWorkOrder(2);

        assertThat(second.get("wo_number").asText()).isEqualTo("WO-00002");
        assertThat(LineFixture.firstSerial(second)).isEqualTo("SAT-000003");
        assertThat(get(ENGINEER, "/api/v1/work-orders").ok()).hasSize(2);
    }

    @Test
    void workOrderStaysOnTheRoutingVersionItWasReleasedWith() {
        JsonNode wo1 = f.releaseWorkOrder(1);
        long v2 = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        put(ADMIN, "/api/v1/routings/" + v2, Map.of("steps", List.of(
                LineFixture.step(f.packout, "Pack only", false, List.of(), List.of(), List.of())))).ok();
        post(ADMIN, "/api/v1/routings/" + v2 + "/release", null).ok();

        JsonNode wo2 = f.releaseWorkOrder(1);

        assertThat(wo2.get("routing_version").asInt()).isEqualTo(2);
        assertThat(wo2.get("units").get(0).get("station_code").asText()).isEqualTo("STN-04");
        JsonNode reread = get(ENGINEER, "/api/v1/work-orders/" + wo1.get("id").asLong()).ok();
        assertThat(reread.get("routing_version").asInt()).isEqualTo(1);
        assertThat(reread.get("units").get(0).get("station_code").asText()).isEqualTo("STN-01");
    }

    @Test
    void productWithoutReleasedRoutingCannotBeReleased() {
        long other = post(ADMIN, "/api/v1/products",
                Map.of("pn", "SAT-2", "name", "Other", "serial_prefix", "SBX")).created().get("id").asLong();

        long id = post(ENGINEER, "/api/v1/work-orders", Map.of("product_id", other, "quantity", 1))
                .created().get("id").asLong();
        post(ENGINEER, "/api/v1/work-orders/" + id + "/release", null).error(409, "NO_RELEASED_ROUTING");
    }

    @Test
    void quantityMustBeInRange() {
        post(ENGINEER, "/api/v1/work-orders", Map.of("product_id", f.productId, "quantity", 0))
                .error(422, "VALIDATION_FAILED");
        post(ENGINEER, "/api/v1/work-orders", Map.of("product_id", f.productId, "quantity", 5001))
                .error(422, "VALIDATION_FAILED");
    }

    @Test
    void onlyEngineersReleaseWorkOrders() {
        post(TECH, "/api/v1/work-orders", Map.of("product_id", f.productId, "quantity", 1)).error(403, "FORBIDDEN");
        post(ADMIN, "/api/v1/work-orders", Map.of("product_id", f.productId, "quantity", 1)).error(403, "FORBIDDEN");
    }

    @Test
    void releaseIsAuditedWithSerialRange() {
        JsonNode wo = f.releaseWorkOrder(2);
        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=work_order&entity_id=" + wo.get("id").asLong()).ok();

        assertThat(audit).extracting(a -> a.get("action").asText()).containsExactly("created", "released");
        assertThat(audit.get(1).get("data").asText()).contains("SAT-000001", "SAT-000002");
        assertThat(audit.get(0).get("actor").asText()).isEqualTo(ENGINEER);
    }

    // ------------------------------------------------------------------ lifecycle
    @Test
    void draftHasNoUnitsUntilReleased() {
        JsonNode draft = f.draftWorkOrder(2);
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.get("units")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from units", Long.class)).isZero();

        long id = draft.get("id").asLong();
        post(ENGINEER, "/api/v1/work-orders/" + id + "/release", null).ok();
        post(ENGINEER, "/api/v1/work-orders/" + id + "/release", null).error(409, "WORK_ORDER_NOT_DRAFT");
    }

    @Test
    void eachProductHasItsOwnSerialSequence() {
        long other = post(ADMIN, "/api/v1/products",
                Map.of("pn", "SAT-2", "name", "Other", "serial_prefix", "SBX")).created().get("id").asLong();
        long r = post(ADMIN, "/api/v1/routings", Map.of("product_id", other)).created().get("id").asLong();
        put(ADMIN, "/api/v1/routings/" + r, Map.of("steps", List.of(
                LineFixture.step(f.packout, "Pack", false, List.of(), List.of(), List.of())))).ok();
        post(ADMIN, "/api/v1/routings/" + r + "/release", null).ok();

        f.releaseWorkOrder(2);
        long wo = post(ENGINEER, "/api/v1/work-orders", Map.of("product_id", other, "quantity", 1))
                .created().get("id").asLong();
        JsonNode released = post(ENGINEER, "/api/v1/work-orders/" + wo + "/release", null).ok();

        assertThat(LineFixture.firstSerial(released)).isEqualTo("SBX-000001");
        post(ADMIN, "/api/v1/products", Map.of("pn", "SAT-3", "name", "Dup", "serial_prefix", "SBX"))
                .error(409, "DUPLICATE");
    }

    @Test
    void cancelOnlyBeforeAnyUnitStarts() {
        JsonNode wo = f.releaseWorkOrder(2);
        long id = wo.get("id").asLong();
        f.scan(TECH, f.kitting, LineFixture.firstSerial(wo));

        post(ENGINEER, "/api/v1/work-orders/" + id + "/cancel", Map.of("reason", "Not needed"))
                .error(409, "WORK_ORDER_STARTED");

        JsonNode other = f.releaseWorkOrder(1);
        JsonNode cancelled = post(ENGINEER, "/api/v1/work-orders/" + other.get("id").asLong() + "/cancel",
                Map.of("reason", "Customer pushed out")).ok();
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("units").get(0).get("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void cancelledUnitCannotBeScanned() {
        JsonNode wo = f.releaseWorkOrder(1);
        post(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong() + "/cancel", Map.of("reason", "x")).ok();
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", LineFixture.firstSerial(wo)))
                .error(409, "UNIT_CANCELLED");
    }

    @Test
    void closeEarlyCancelsQueuedUnitsAndLetsStartedOnesFinish() {
        JsonNode wo = f.releaseWorkOrder(3);
        long id = wo.get("id").asLong();
        String started = LineFixture.firstSerial(wo);
        f.scan(TECH, f.kitting, started);

        JsonNode closing = post(ENGINEER, "/api/v1/work-orders/" + id + "/close", Map.of("reason", "Demand cut")).ok();
        assertThat(closing.get("status").asText()).isEqualTo("RELEASED");
        assertThat(closing.get("closed_early").asBoolean()).isTrue();
        assertThat(closing.get("unit_counts").get("CANCELLED").asInt()).isEqualTo(2);
        put(ENGINEER, "/api/v1/work-orders/" + id + "/quantity", Map.of("quantity", 5)).error(409, "WORK_ORDER_CLOSING");

        f.doSimpleStep(f.kitting, started);  // the started unit finishes normally
        f.doHarnessStep(started, "SN-1");
        f.doSimpleStep(f.packout, started);

        JsonNode closed = get(ENGINEER, "/api/v1/work-orders/" + id).ok();
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("unit_counts").get("COMPLETE").asInt()).isEqualTo(1);
    }

    @Test
    void quantityUpCreatesUnitsAndDownRemovesOnlyQueuedOnes() {
        JsonNode wo = f.releaseWorkOrder(2);
        long id = wo.get("id").asLong();
        f.scan(TECH, f.kitting, LineFixture.firstSerial(wo));

        JsonNode up = put(ENGINEER, "/api/v1/work-orders/" + id + "/quantity", Map.of("quantity", 4)).ok();
        assertThat(up.get("quantity").asInt()).isEqualTo(4);
        assertThat(up.get("units")).extracting(u -> u.get("serial").asText())
                .containsExactly("SAT-000001", "SAT-000002", "SAT-000003", "SAT-000004");

        put(ENGINEER, "/api/v1/work-orders/" + id + "/quantity", Map.of("quantity", 0)).error(422, "VALIDATION_FAILED");
        f.scan(TECH, f.kitting, "SAT-000002");                    // 2 started, 2 queued
        put(ENGINEER, "/api/v1/work-orders/" + id + "/quantity", Map.of("quantity", 1))
                .error(409, "NOT_ENOUGH_QUEUED_UNITS");
        JsonNode down = put(ENGINEER, "/api/v1/work-orders/" + id + "/quantity", Map.of("quantity", 2)).ok();
        assertThat(down.get("unit_counts").get("CANCELLED").asInt()).isEqualTo(2);
        assertThat(down.get("unit_counts").get("IN_PROCESS").asInt()).isEqualTo(2);
        assertThat(down.get("units")).filteredOn(u -> u.get("status").asText().equals("CANCELLED"))
                .extracting(u -> u.get("serial").asText()).containsExactlyInAnyOrder("SAT-000003", "SAT-000004");
    }

    @Test
    void workOrderClosesAutomaticallyWhenEveryUnitIsDoneOrScrapped() {
        JsonNode wo = f.releaseWorkOrder(1);
        String s = LineFixture.firstSerial(wo);
        f.doSimpleStep(f.kitting, s);
        f.doHarnessStep(s, "SN-9");
        assertThat(get(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong()).ok().get("status").asText())
                .isEqualTo("RELEASED");
        f.doSimpleStep(f.packout, s);
        JsonNode closed = get(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong()).ok();
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.get("closed_at").asText()).isNotBlank();
    }
}
