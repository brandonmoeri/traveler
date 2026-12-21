package com.traveler.mes.hold;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HoldTest extends IntegrationTest {
    LineFixture f;
    String serial;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
        serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
    }

    long hold(String reason) {
        return post(ENGINEER, "/api/v1/units/" + serial + "/holds", Map.of("reason", reason)).created()
                .get("id").asLong();
    }

    JsonNode release(long holdId) {
        return post(ENGINEER, "/api/v1/holds/" + holdId + "/release", Map.of("notes", "Checked OK")).ok();
    }

    String status() {
        return get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit").get("status").asText();
    }

    @Test
    void heldUnitCannotBeScannedAndTheTechnicianIsToldWhy() {
        hold("Suspect connector lot");

        assertThat(status()).isEqualTo("ON_HOLD");
        JsonNode err = post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", serial))
                .error(409, "UNIT_ON_HOLD");
        assertThat(err.get("message").asText()).contains(serial, "hold rack");
        assertThat(err.get("details")).extracting(n -> n.asText()).containsExactly("MANUAL: Suspect connector lot");
        assertThat(get(TECH, "/api/v1/stations/" + f.kitting + "/queue").ok()).isEmpty();
    }

    @Test
    void holdFreezesAnOpenExecution() {
        JsonNode ex = f.scan(TECH, f.kitting, serial);
        long id = ex.get("execution_id").asLong();
        long item = ex.get("checklist").get(0).get("item_id").asLong();
        hold("Stop");

        put(TECH, "/api/v1/executions/" + id + "/checklist/" + item, Map.of("checked", true)).error(409, "UNIT_ON_HOLD");
        f.complete(TECH, id).error(409, "UNIT_ON_HOLD");
    }

    @Test
    void releasingTheOnlyHoldRestoresQueuedWhenNoWorkStarted() {
        long h = hold("Check");
        JsonNode released = release(h);

        assertThat(released.get("active").asBoolean()).isFalse();
        assertThat(released.get("released_by").asText()).isEqualTo(ENGINEER);
        assertThat(released.get("unit_status").asText()).isEqualTo("QUEUED");
    }

    @Test
    void releasingRestoresInProcessAndTheOpenExecutionResumes() {
        long exId = f.scan(TECH, f.kitting, serial).get("execution_id").asLong();
        release(hold("Check"));

        assertThat(status()).isEqualTo("IN_PROCESS");
        assertThat(f.scan(TECH, f.kitting, serial).get("execution_id").asLong()).isEqualTo(exId);
    }

    @Test
    void holdsStackUntilTheLastOneIsReleased() {
        long first = hold("Defect review");
        long second = hold("Lot trace L5530");

        release(first);
        assertThat(status()).isEqualTo("ON_HOLD");
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", serial)).error(409, "UNIT_ON_HOLD");

        release(second);
        assertThat(status()).isEqualTo("QUEUED");
        assertThat(get(ENGINEER, "/api/v1/units/" + serial + "/holds").ok()).hasSize(2);
        assertThat(get(ENGINEER, "/api/v1/holds").ok()).isEmpty();
    }

    @Test
    void completeUnitReturnsToCompleteAfterRelease() {
        f.doSimpleStep(f.kitting, serial);
        f.doHarnessStep(serial, "SN-1");
        f.doSimpleStep(f.packout, serial);
        long h = hold("Shipped-lot investigation");
        assertThat(status()).isEqualTo("ON_HOLD");

        release(h);
        assertThat(status()).isEqualTo("COMPLETE");
    }

    @Test
    void holdCannotBeReleasedTwice() {
        long h = hold("x");
        release(h);
        post(ENGINEER, "/api/v1/holds/" + h + "/release", Map.of("notes", "again")).error(409, "HOLD_ALREADY_RELEASED");
        post(ENGINEER, "/api/v1/holds/99999/release", Map.of("notes", "n")).error(404, "HOLD_NOT_FOUND");
    }

    @Test
    void scrappedUnitCannotBeHeld() {
        jdbc.update("update units set status = 'SCRAPPED', current_step_id = null where serial = ?", serial);

        post(ENGINEER, "/api/v1/units/" + serial + "/holds", Map.of("reason", "x")).error(409, "UNIT_SCRAPPED");
        post(TECH, "/api/v1/stations/" + f.kitting + "/scan", Map.of("serial", serial)).error(409, "UNIT_SCRAPPED");
    }

    @Test
    void reasonAndNotesAreRequiredAndOnlyEngineersManageHolds() {
        post(ENGINEER, "/api/v1/units/" + serial + "/holds", Map.of("reason", "")).error(422, "VALIDATION_FAILED");
        post(TECH, "/api/v1/units/" + serial + "/holds", Map.of("reason", "x")).error(403, "FORBIDDEN");
        long h = hold("x");
        post(ENGINEER, "/api/v1/holds/" + h + "/release", Map.of()).error(422, "VALIDATION_FAILED");
        post(TECH, "/api/v1/holds/" + h + "/release", Map.of("notes", "n")).error(403, "FORBIDDEN");
        post(ENGINEER, "/api/v1/units/NOPE/holds", Map.of("reason", "x")).error(404, "UNIT_NOT_FOUND");
    }

    @Test
    void placeAndReleaseAreAuditedWithWhoAndWhen() {
        long h = hold("Suspect");
        release(h);

        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=hold&entity_id=" + h).ok();
        assertThat(audit).extracting(a -> a.get("action").asText()).containsExactly("placed", "released");
        assertThat(audit).allSatisfy(a -> {
            assertThat(a.get("actor").asText()).isEqualTo(ENGINEER);
            assertThat(a.get("at").asText()).isEqualTo("2026-12-21T08:00:00Z");
        });
    }
}
