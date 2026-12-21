package com.traveler.mes.defect;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Workflow 3: defects, dispositions, rework part review, hard measurement limits. */
class DefectTest extends IntegrationTest {
    LineFixture f;
    JsonNode wo;
    String serial;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
        wo = f.releaseWorkOrder(2);
        serial = LineFixture.firstSerial(wo);
    }

    JsonNode flag(String description) {
        return post(TECH, "/api/v1/units/" + serial + "/defects",
                Map.of("category", "Damaged part", "description", description)).created();
    }

    Response dispose(long defectId, String decision, Long stepId) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("decision", decision, "notes", "Engineering review"));
        if (stepId != null) body.put("rework_to_step_id", stepId);
        return post(ENGINEER, "/api/v1/defects/" + defectId + "/disposition", body);
    }

    String status() {
        return get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit").get("status").asText();
    }

    long stepId(int seq) {
        return get(ADMIN, "/api/v1/routings/" + f.routingId).ok().get("steps").get(seq - 1).get("id").asLong();
    }

    /** Kitting and harness done; the unit waits at pack-out. */
    void buildToPackout() {
        f.doSimpleStep(f.kitting, serial);
        f.doHarnessStep(serial, "SN-1");
    }

    @Test
    void technicianFlagOpensTicketAndDefectHold() {
        f.scan(TECH, f.kitting, serial);
        JsonNode d = flag("Scratched panel");

        assertThat(d.get("defect_number").asText()).isEqualTo("D-00001");
        assertThat(d.get("source").asText()).isEqualTo("TECHNICIAN");
        assertThat(d.get("status").asText()).isEqualTo("OPEN");
        assertThat(d.get("step_seq").asInt()).isEqualTo(1);
        assertThat(d.get("opened_by").asText()).isEqualTo(TECH);
        assertThat(status()).isEqualTo("ON_HOLD");
        assertThat(get(ENGINEER, "/api/v1/defects?status=OPEN").ok()).hasSize(1);
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", serial)).error(409, "UNIT_ON_HOLD");
    }

    @Test
    void defectHoldCannotBeReleasedByHandButAdminCanOverride() {
        flag("x");
        long holdId = get(ENGINEER, "/api/v1/units/" + serial + "/holds").ok().get(0).get("id").asLong();

        JsonNode err = post(ENGINEER, "/api/v1/holds/" + holdId + "/release", Map.of("notes", "n"))
                .error(409, "HOLD_TYPE_MISMATCH");
        assertThat(err.get("message").asText()).contains("D-00001");
        post(ENGINEER, "/api/v1/holds/" + holdId + "/override", Map.of("reason", "r")).error(403, "FORBIDDEN");
        post(ADMIN, "/api/v1/holds/" + holdId + "/override", Map.of("reason", "")).error(422, "VALIDATION_FAILED");

        JsonNode overridden = post(ADMIN, "/api/v1/holds/" + holdId + "/override",
                Map.of("reason", "MRB verbal approval")).ok();
        assertThat(overridden.get("release_notes").asText()).isEqualTo("ADMIN OVERRIDE: MRB verbal approval");
        assertThat(status()).isEqualTo("QUEUED");
        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=hold&entity_id=" + holdId).ok();
        assertThat(audit.get(1).get("action").asText()).isEqualTo("overridden");
        assertThat(audit.get(1).get("actor").asText()).isEqualTo(ADMIN);

        // the ticket is still open and can be dispositioned afterwards
        dispose(get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong(), "USE_AS_IS", null).ok();
    }

    @Test
    void useAsIsReleasesOnlyItsOwnHold() {
        long d = flag("Cosmetic").get("id").asLong();
        long manual = post(ENGINEER, "/api/v1/units/" + serial + "/holds", Map.of("reason", "Audit")).created()
                .get("id").asLong();

        JsonNode done = dispose(d, "USE_AS_IS", null).ok();
        assertThat(done.get("status").asText()).isEqualTo("DISPOSITIONED");
        assertThat(done.get("disposition").get("decided_by").asText()).isEqualTo(ENGINEER);
        assertThat(done.get("disposition").get("decided_at").asText()).isEqualTo("2026-12-21T08:00:00Z");
        assertThat(status()).isEqualTo("ON_HOLD"); // the manual hold remains

        post(ENGINEER, "/api/v1/holds/" + manual + "/release", Map.of("notes", "ok")).ok();
        assertThat(status()).isEqualTo("QUEUED");
        dispose(d, "SCRAP", null).error(409, "DEFECT_NOT_OPEN");
    }

    @Test
    void scrapEndsTheUnitReleasesAllHoldsAndClosesOtherDefects() {
        long d1 = flag("Cracked frame").get("id").asLong();
        long d2 = flag("Bent pin").get("id").asLong();
        post(ENGINEER, "/api/v1/units/" + serial + "/holds", Map.of("reason", "Audit")).created();

        dispose(d1, "SCRAP", null).ok();

        assertThat(status()).isEqualTo("SCRAPPED");
        assertThat(get(ENGINEER, "/api/v1/units/" + serial + "/holds").ok())
                .allSatisfy(h -> assertThat(h.get("active").asBoolean()).isFalse());
        JsonNode other = get(ENGINEER, "/api/v1/defects/" + d2).ok().get("defect");
        assertThat(other.get("status").asText()).isEqualTo("CLOSED");
        assertThat(other.get("closed_note").asText()).isEqualTo("Unit scrapped through D-00001");
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", serial)).error(409, "UNIT_SCRAPPED");
    }

    @Test
    void workOrderCompletesWhenRemainingUnitsAreScrapped() {
        String second = wo.get("units").get(1).get("serial").asText();
        f.doSimpleStep(f.kitting, second);
        f.doHarnessStep(second, "SN-2");
        f.doSimpleStep(f.packout, second);

        dispose(flag("Dropped").get("id").asLong(), "SCRAP", null).ok();

        assertThat(get(ENGINEER, "/api/v1/work-orders/" + wo.get("id").asLong()).ok().get("status").asText())
                .isEqualTo("CLOSED");
    }

    @Test
    void reworkSendsUnitBackAndRequiresEveryLaterPartToBeKeptOrRemoved() {
        buildToPackout();
        JsonNode pack = f.scan(TECH, f.packout, serial);
        long d = flag("Harness chafed").get("id").asLong();

        JsonNode detail = get(ENGINEER, "/api/v1/defects/" + d).ok();
        assertThat(detail.get("rework_targets")).extracting(s -> s.get("seq").asInt()).containsExactly(1, 2, 3);
        assertThat(detail.get("rework_allowed").asBoolean()).isTrue();

        JsonNode done = dispose(d, "REWORK", stepId(2)).ok();
        assertThat(done.get("disposition").get("rework_to_step_seq").asInt()).isEqualTo(2);

        JsonNode traveler = get(ENGINEER, "/api/v1/units/" + serial).ok();
        assertThat(traveler.get("unit").get("status").asText()).isEqualTo("IN_PROCESS");
        assertThat(traveler.get("unit").get("station_code").asText()).isEqualTo("STN-02");
        assertThat(traveler.get("steps").get(1).get("executions").get(0).get("status").asText()).isEqualTo("SUPERSEDED");
        assertThat(traveler.get("steps").get(2).get("executions").get(0).get("execution_id").asLong())
                .isEqualTo(pack.get("execution_id").asLong());
        assertThat(traveler.get("steps").get(2).get("executions").get(0).get("status").asText()).isEqualTo("SUPERSEDED");
        assertThat(traveler.get("steps").get(0).get("executions").get(0).get("status").asText()).isEqualTo("COMPLETE");

        // four parts were installed at step 2: all must be reviewed before the unit can be scanned
        JsonNode review = get(TECH, "/api/v1/units/" + serial + "/rework-review").ok();
        assertThat(review).hasSize(4);
        JsonNode blocked = post(TECH, "/api/v1/stations/" + f.harness + "/scan", Map.of("serial", serial))
                .error(409, "REWORK_REVIEW_PENDING");
        assertThat(blocked.get("details")).hasSize(4);

        long harnessReview = review.get(0).get("id").asLong();
        post(TECH, "/api/v1/rework-reviews/" + harnessReview, Map.of("decision", "REMOVE"))
                .error(422, "REASON_REQUIRED");
        post(TECH, "/api/v1/rework-reviews/" + harnessReview, Map.of("decision", "REMOVE", "reason", "Chafed harness"))
                .ok();
        for (int i = 1; i < 4; i++) {
            post(TECH, "/api/v1/rework-reviews/" + review.get(i).get("id").asLong(), Map.of("decision", "KEEP")).ok();
        }
        post(TECH, "/api/v1/rework-reviews/" + harnessReview, Map.of("decision", "KEEP"))
                .error(409, "REWORK_REVIEW_DECIDED");

        // redo step 2: attempt 2; kept parts still count, only the removed harness is missing
        JsonNode redo = f.scan(TECH, f.harness, serial);
        assertThat(redo.get("attempt").asInt()).isEqualTo(2);
        assertThat(redo.get("missing")).extracting(n -> n.asText()).containsExactly(
                "Checklist: Harness routed", "Part 100-2231: 0 of 1 installed", "Measurement: Continuity");
        long id = redo.get("execution_id").asLong();
        f.checkAll(TECH, redo);
        f.install(TECH, id, "100-2231|L9000").ok();
        f.measure(TECH, id, LineFixture.specId(redo, "Continuity"), 0.3).ok();
        f.complete(TECH, id).ok();
        f.doSimpleStep(f.packout, serial);
        assertThat(status()).isEqualTo("COMPLETE");

        JsonNode parts = get(ENGINEER, "/api/v1/units/" + serial).ok().get("parts");
        assertThat(parts).hasSize(5);
        assertThat(parts.get(0).get("removed_reason").asText()).isEqualTo("Chafed harness");
    }

    @Test
    void reworkTargetMustBeAtOrBeforeWhereTheDefectWasFound() {
        f.doSimpleStep(f.kitting, serial);
        f.scan(TECH, f.harness, serial);
        long d = flag("x").get("id").asLong();

        dispose(d, "REWORK", stepId(3)).error(422, "INVALID_REWORK_STEP");
        dispose(d, "REWORK", null).error(422, "REWORK_STEP_REQUIRED");
        dispose(d, "REWORK", 99999L).error(422, "INVALID_REWORK_STEP");
        dispose(d, "REWORK", stepId(2)).ok();
        assertThat(get(TECH, "/api/v1/units/" + serial + "/rework-review").ok()).isEmpty();
        f.scan(TECH, f.harness, serial); // nothing to review: work resumes at once
    }

    @Test
    void reworkLimitLeavesOnlyUseAsIsOrScrap() {
        long v2 = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        put(ADMIN, "/api/v1/routings/" + v2, Map.of("steps", f.defaultSteps(), "max_rework_loops", 1)).ok();
        post(ADMIN, "/api/v1/routings/" + v2 + "/release", null).ok();
        serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        long kitStep = get(ADMIN, "/api/v1/routings/" + v2).ok().get("steps").get(0).get("id").asLong();

        f.scan(TECH, f.kitting, serial);
        dispose(flag("first").get("id").asLong(), "REWORK", kitStep).ok();
        long second = flag("second").get("id").asLong();

        JsonNode detail = get(ENGINEER, "/api/v1/defects/" + second).ok();
        assertThat(detail.get("rework_count").asInt()).isEqualTo(1);
        assertThat(detail.get("rework_allowed").asBoolean()).isFalse();
        JsonNode err = dispose(second, "REWORK", kitStep).error(409, "REWORK_LIMIT_REACHED");
        assertThat(err.get("message").asText()).contains("use as-is or scrap");
        assertThat(status()).isEqualTo("ON_HOLD"); // blocked, not scrapped
        dispose(second, "SCRAP", null).ok();
    }

    @Test
    void reworkOfACompleteUnitLeavesItsClosedWorkOrderClosed() {
        String second = wo.get("units").get(1).get("serial").asText();
        for (String s : List.of(serial, second)) {
            f.doSimpleStep(f.kitting, s);
            f.doHarnessStep(s, "SN-" + s);
            f.doSimpleStep(f.packout, s);
        }
        long woId = wo.get("id").asLong();
        assertThat(get(ENGINEER, "/api/v1/work-orders/" + woId).ok().get("status").asText()).isEqualTo("CLOSED");

        long d = flag("Found at final inspection").get("id").asLong();
        assertThat(get(ENGINEER, "/api/v1/defects/" + d).ok().get("defect").has("step_seq")).isFalse();
        dispose(d, "REWORK", stepId(3)).ok();

        // CLOSED is final: the reworked unit is still tracked through its own status
        assertThat(get(ENGINEER, "/api/v1/work-orders/" + woId).ok().get("status").asText()).isEqualTo("CLOSED");
        assertThat(status()).isEqualTo("IN_PROCESS");
    }

    // ------------------------------------------------------------------ hard limits
    @Test
    void hardLimitBreachOpensDefectAndBlocksTheStep() {
        f.doSimpleStep(f.kitting, serial);
        JsonNode ex = f.scan(TECH, f.harness, serial);
        long id = ex.get("execution_id").asLong();

        JsonNode fail = f.measure(TECH, id, LineFixture.specId(ex, "Continuity"), 3.5).ok();
        assertThat(fail.get("result").asText()).isEqualTo("FAIL");
        assertThat(fail.get("defect_number").asText()).isEqualTo("D-00001");
        assertThat(fail.get("message").asText()).contains("Defect D-00001 opened", "hold rack");

        JsonNode defect = get(ENGINEER, "/api/v1/defects").ok().get(0);
        assertThat(defect.get("source").asText()).isEqualTo("MEASUREMENT");
        assertThat(defect.get("description").asText()).isEqualTo("Continuity = 3.5 ohm, outside hard limits 0.0–1.0 ohm.");
        assertThat(status()).isEqualTo("ON_HOLD");
        f.complete(TECH, id).error(409, "UNIT_ON_HOLD");
    }

    @Test
    void useAsIsWaivesTheReadingSoTheStepCanComplete() {
        f.doSimpleStep(f.kitting, serial);
        JsonNode ex = f.scan(TECH, f.harness, serial);
        long id = ex.get("execution_id").asLong();
        f.measure(TECH, id, LineFixture.specId(ex, "Continuity"), 1.2).ok();
        long d = get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong();

        dispose(d, "USE_AS_IS", null).ok();

        JsonNode view = get(TECH, "/api/v1/executions/" + id).ok();
        assertThat(view.get("measurements").get(0).get("waived").asBoolean()).isTrue();
        assertThat(view.get("missing")).extracting(n -> n.asText()).doesNotContain(
                "Measurement: Continuity is outside hard limits");
        f.checkAll(TECH, view);
        f.install(TECH, id, "100-2231|L1").ok();
        f.install(TECH, id, "100-2240|L1").ok();
        f.install(TECH, id, "100-2240|L1").ok();
        f.install(TECH, id, "200-0042|L1|SN-1").ok();
        f.complete(TECH, id).ok();
    }

    @Test
    void reworkToTheSameStepRequiresANewReading() {
        f.doSimpleStep(f.kitting, serial);
        JsonNode ex = f.scan(TECH, f.harness, serial);
        f.measure(TECH, ex.get("execution_id").asLong(), LineFixture.specId(ex, "Continuity"), 1.2).ok();
        long d = get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong();

        dispose(d, "REWORK", stepId(2)).ok();

        JsonNode redo = f.scan(TECH, f.harness, serial);
        assertThat(redo.get("attempt").asInt()).isEqualTo(2);
        assertThat(redo.get("measurements").get(0).has("value")).isFalse();
    }
}
