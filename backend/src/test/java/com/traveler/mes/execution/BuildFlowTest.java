package com.traveler.mes.execution;

import static org.assertj.core.api.Assertions.assertThat;
import com.traveler.mes.common.Nulls;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Workflow 1, "Build a unit", end to end through the API. */
class BuildFlowTest extends IntegrationTest {
    LineFixture f;
    JsonNode wo;
    String serial;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
        wo = f.releaseWorkOrder(2);
        serial = LineFixture.firstSerial(wo);
    }

    @Test
    void unitTravelsTheWholeRoutingAndCompletes() {
        JsonNode kit = f.scan(TECH, f.kitting, serial);
        assertThat(kit.get("step").get("seq").asInt()).isEqualTo(1);
        assertThat(kit.get("step").get("total_steps").asInt()).isEqualTo(3);
        assertThat(kit.get("unit").get("status").asText()).isEqualTo("IN_PROCESS");
        assertThat(kit.get("ready_to_complete").asBoolean()).isFalse();
        assertThat(get(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong()).ok().get("status").asText())
                .isEqualTo("RELEASED");

        f.checkAll(TECH, kit);
        JsonNode moved = f.complete(TECH, kit.get("execution_id").asLong()).ok();
        assertThat(moved.get("next_station_code").asText()).isEqualTo("STN-02");
        assertThat(moved.get("message").asText()).isEqualTo("Step done. Move the unit to STN-02 Harness Install.");

        f.doHarnessStep(serial, "SN-1");
        JsonNode done = f.doSimpleStep(f.packout, serial);

        assertThat(done.get("unit_status").asText()).isEqualTo("COMPLETE");
        assertThat(done.get("message").asText()).isEqualTo("Unit complete.");
        JsonNode traveler = get(ENGINEER, "/api/v1/units/" + serial).ok();
        assertThat(traveler.get("unit").get("status").asText()).isEqualTo("COMPLETE");
        assertThat(traveler.get("unit").has("station_code")).isFalse();
        assertThat(traveler.get("steps")).allSatisfy(s ->
                assertThat(s.get("executions").get(0).get("status").asText()).isEqualTo("COMPLETE"));
        assertThat(traveler.get("parts")).hasSize(4);
        assertThat(traveler.get("steps").get(1).get("executions").get(0).get("measurements").get(0)
                .get("value").asDouble()).isEqualTo(0.4);

        // scanning a complete unit is blocked
        post(TECH, "/api/v1/stations/" + f.packout + "/scan", Map.of("serial", serial)).error(409, "UNIT_COMPLETE");
    }

    @Test
    void workOrderCompletesWhenItsLastUnitCompletes() {
        String second = wo.get("units").get(1).get("serial").asText();
        for (String s : List.of(serial, second)) {
            f.doSimpleStep(f.kitting, s);
            f.doHarnessStep(s, "SN-" + s);
            f.doSimpleStep(f.packout, s);
        }
        JsonNode reread = get(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong()).ok();
        assertThat(reread.get("status").asText()).isEqualTo("CLOSED");
        assertThat(reread.get("unit_counts").get("COMPLETE").asInt()).isEqualTo(2);
    }

    @Test
    void scanAtWrongStationSaysWhereTheUnitBelongs() {
        JsonNode err = post(TECH, "/api/v1/stations/" + f.harness + "/scan", Map.of("serial", serial))
                .error(409, "WRONG_STATION");
        assertThat(err.get("message").asText()).isEqualTo("This unit belongs at STN-01 Kitting (step 1: Kit).");
    }

    @Test
    void unknownSerialIsNotFound() {
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", "NOPE")).error(404, "UNIT_NOT_FOUND");
    }

    @Test
    void rescanResumesTheOpenExecution() {
        long first = f.scan(TECH, f.kitting, serial).get("execution_id").asLong();
        JsonNode again = f.scan(TECH2, f.kitting, serial);

        assertThat(again.get("execution_id").asLong()).isEqualTo(first);
        assertThat(again.get("attempt").asInt()).isEqualTo(1);
    }

    @Test
    void completeIsRefusedUntilEverythingRequiredIsDone() {
        f.doSimpleStep(f.kitting, serial);
        JsonNode ex = f.scan(TECH, f.harness, serial);
        long id = ex.get("execution_id").asLong();

        JsonNode err = f.complete(TECH, id).error(422, "STEP_INCOMPLETE");
        assertThat(err.get("details")).extracting(n -> n.asText()).containsExactly(
                "Checklist: Harness routed",
                "Part 100-2231: 0 of 1 installed",
                "Part 100-2240: 0 of 2 installed",
                "Part 200-0042: 0 of 1 installed",
                "Measurement: Continuity");
        // optional checklist item and optional Torque measurement are not listed

        f.checkAll(TECH, ex);
        f.install(TECH, id, "100-2231|L1").ok();
        f.install(TECH, id, "100-2240|L2").ok();
        f.install(TECH, id, "200-0042|L3|SN-9").ok();
        JsonNode view = f.measure(TECH, id, LineFixture.specId(ex, "Continuity"), 0.2).ok();
        assertThat(view.get("in_spec").asBoolean()).isTrue();

        err = f.complete(TECH, id).error(422, "STEP_INCOMPLETE");
        assertThat(err.get("details")).extracting(n -> n.asText()).containsExactly("Part 100-2240: 1 of 2 installed");

        f.install(TECH, id, "100-2240|L2").ok();
        assertThat(get(TECH, "/api/v1/executions/" + id).ok().get("ready_to_complete").asBoolean()).isTrue();
        f.complete(TECH, id).ok();
        f.complete(TECH, id).error(409, "EXECUTION_NOT_OPEN");
    }

    @Test
    void uncheckingAChecklistItemMakesItMissingAgain() {
        JsonNode ex = f.scan(TECH, f.kitting, serial);
        long id = ex.get("execution_id").asLong();
        long item = ex.get("checklist").get(0).get("item_id").asLong();

        JsonNode checked = put(TECH, "/api/v1/executions/" + id + "/checklist/" + item, Map.of("checked", true)).ok();
        assertThat(checked.get("checklist").get(0).get("checked_by").asText()).isEqualTo(TECH);
        JsonNode unchecked = put(TECH, "/api/v1/executions/" + id + "/checklist/" + item, Map.of("checked", false)).ok();

        assertThat(unchecked.get("missing")).extracting(n -> n.asText()).containsExactly("Checklist: Kit verified");
        put(TECH, "/api/v1/executions/" + id + "/checklist/99999", Map.of("checked", true))
                .error(404, "CHECKLIST_ITEM_NOT_FOUND");
    }

    @Test
    void warningReadingIsFlaggedButTheStepCanCompleteAndLatestReadingCounts() {
        f.doSimpleStep(f.kitting, serial);
        JsonNode ex = f.scan(TECH, f.harness, serial);
        long id = ex.get("execution_id").asLong();
        long continuity = LineFixture.specId(ex, "Continuity");

        JsonNode warn = f.measure(TECH, id, continuity, 0.9).ok();
        assertThat(warn.get("result").asText()).isEqualTo("WARN");
        assertThat(warn.get("in_spec").asBoolean()).isTrue();
        assertThat(warn.get("message").asText()).isEqualTo("Warning: outside max 0.8 ohm. You can still complete the step.");
        assertThat(warn.has("defect_number")).isFalse();

        f.measure(TECH, id, continuity, 0.5).ok();
        JsonNode line = get(TECH, "/api/v1/executions/" + id).ok().get("measurements").get(0);
        assertThat(line.get("value").asDouble()).isEqualTo(0.5);
        assertThat(line.get("result").asText()).isEqualTo("PASS");
        assertThat(line.get("warn_max").asDouble()).isEqualTo(0.8);

        f.measure(TECH, id, continuity, 0.85).ok();
        f.checkAll(TECH, ex);
        f.install(TECH, id, "100-2231|L1").ok();
        f.install(TECH, id, "100-2240|L1").ok();
        f.install(TECH, id, "100-2240|L1").ok();
        f.install(TECH, id, "200-0042|L1|SN-1").ok();
        f.complete(TECH, id).ok();

        f.measure(TECH, id, 99999, 1).error(409, "EXECUTION_NOT_OPEN");
    }

    @Test
    void stationQueueListsWorkableUnitsOldestFirst() {
        f.doSimpleStep(f.kitting, serial);
        clock.advance(Duration.ofMinutes(5));
        f.doSimpleStep(f.kitting, wo.get("units").get(1).get("serial").asText());

        JsonNode queue = get(TECH, "/api/v1/stations/" + f.harness + "/queue").ok();
        assertThat(queue).extracting(u -> u.get("serial").asText())
                .containsExactly(serial, wo.get("units").get(1).get("serial").asText());
        assertThat(get(TECH, "/api/v1/stations/" + f.kitting + "/queue").ok()).isEmpty();
    }

    @Test
    void testStepsCannotBeCompletedByHand() {
        long v2 = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        put(ADMIN, "/api/v1/routings/" + v2, Map.of("steps", List.of(
                LineFixture.step(f.tvac, "TVAC", true, List.of(), List.of(), List.of())))).ok();
        post(ADMIN, "/api/v1/routings/" + v2 + "/release", null).ok();
        String s = LineFixture.firstSerial(f.releaseWorkOrder(1));

        JsonNode ex = f.scan(TECH, f.tvac, s);
        assertThat(ex.get("ready_to_complete").asBoolean()).isFalse();
        f.complete(TECH, ex.get("execution_id").asLong()).error(409, "TEST_STEP_AUTOMATED");
    }

    @Test
    void searchFiltersUnits() {
        f.doSimpleStep(f.kitting, serial);

        assertThat(get(ENGINEER, "/api/v1/units?status=QUEUED").ok().get("items")).hasSize(1);
        assertThat(get(ENGINEER, "/api/v1/units?station_id=" + f.harness).ok().get("items"))
                .extracting(u -> u.get("serial").asText()).containsExactly(serial);
        assertThat(get(ENGINEER, "/api/v1/units?q=000002").ok().get("items")).hasSize(1);
        assertThat(get(ENGINEER, "/api/v1/units?work_order_id=" + wo.get("id").asLong()).ok().get("items")).hasSize(2);
    }

    @Test
    void unitListPagesWithACursor() {
        f.releaseWorkOrder(3);                       // 5 units in all
        java.util.List<String> seen = new java.util.ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = get(ENGINEER, "/api/v1/units?limit=2" + (cursor == null ? "" : "&cursor=" + cursor)).ok();
            page.get("items").forEach(u -> seen.add(u.get("serial").asText()));
            cursor = page.has("next_cursor") ? page.get("next_cursor").asText() : null;
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactly("SAT-000001", "SAT-000002", "SAT-000003", "SAT-000004", "SAT-000005");
        get(ENGINEER, "/api/v1/units?cursor=not-a-cursor").error(422, "BAD_CURSOR");
        get(ENGINEER, "/api/v1/units?limit=501").error(422, "BAD_LIMIT");
    }

    @Test
    void unitLabelIsADataMatrixOfTheSerialWithProductRevisionAndDateCode() throws Exception {
        var res = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/units/" + serial + "/label.svg")
                        .with(Nulls.require(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(TECH), "user")))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentType()).startsWith("image/svg+xml");
        String svg = res.getContentAsString();
        assertThat(svg).startsWith("<svg").contains(serial, "SAT-1 Rev A", "DC 2652").contains("<path");
    }

    @Test
    void everyStateChangeIsAudited() {
        f.doSimpleStep(f.kitting, serial);
        long unitId = get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit").get("id").asLong();

        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=unit&entity_id=" + unitId).ok();
        assertThat(audit).extracting(a -> a.get("action").asText()).containsExactly("status_changed", "moved");
        assertThat(audit).allSatisfy(a -> assertThat(a.get("actor").asText()).isEqualTo(TECH));
    }
}
