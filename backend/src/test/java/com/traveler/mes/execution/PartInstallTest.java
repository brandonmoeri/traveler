package com.traveler.mes.execution;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PartInstallTest extends IntegrationTest {
    LineFixture f;
    JsonNode wo;
    String serial;
    long exId;

    @BeforeEach
    void atHarnessStep() {
        f = LineFixture.create(this);
        wo = f.releaseWorkOrder(2);
        serial = LineFixture.firstSerial(wo);
        f.doSimpleStep(f.kitting, serial);
        exId = f.scan(TECH, f.harness, serial).get("execution_id").asLong();
    }

    @Test
    void barcodeInstallRecordsLotAndShowsOnTheStep() {
        JsonNode view = f.install(TECH, exId, "100-2240|L5530").ok();

        JsonNode connector = view.get("parts").get(1);
        assertThat(connector.get("pn").asText()).isEqualTo("100-2240");
        assertThat(connector.get("installed_qty").asInt()).isEqualTo(1);
        assertThat(connector.get("required_qty").asInt()).isEqualTo(2);
        assertThat(connector.get("installs").get(0).get("lot").asText()).isEqualTo("L5530");
        assertThat(connector.get("installs").get(0).get("installed_by").asText()).isEqualTo(TECH);
    }

    @Test
    void manualEntryWithQuantity() {
        JsonNode view = post(TECH, "/api/v1/executions/" + exId + "/parts",
                Map.of("pn", "100-2240", "lot", "L5530", "qty", 2)).ok();
        assertThat(view.get("parts").get(1).get("installed_qty").asInt()).isEqualTo(2);
    }

    @Test
    void rejectsPartsThatDoNotBelong() {
        f.install(TECH, exId, "999-0000|L1").error(422, "PART_NUMBER_UNKNOWN");
        f.part("300-0001", "Unrelated", "LOT");
        f.install(TECH, exId, "300-0001|L1").error(409, "PART_NOT_REQUIRED");
        f.install(TECH, exId, "garbage").error(422, "BAD_BARCODE");
        post(TECH, "/api/v1/executions/" + exId + "/parts", Map.of("pn", "100-2240")).error(422, "LOT_REQUIRED");
        post(TECH, "/api/v1/executions/" + exId + "/parts", Map.of("lot", "L1")).error(422, "PART_NUMBER_REQUIRED");
    }

    @Test
    void cannotInstallMoreThanTheStepRequires() {
        f.install(TECH, exId, "100-2240|L1").ok();
        post(TECH, "/api/v1/executions/" + exId + "/parts", Map.of("pn", "100-2240", "lot", "L1", "qty", 2))
                .error(409, "PART_QTY_EXCEEDED");
        f.install(TECH, exId, "100-2240|L1").ok();
        JsonNode err = f.install(TECH, exId, "100-2240|L1").error(409, "PART_QTY_EXCEEDED");
        assertThat(err.get("message").asText()).isEqualTo("All 2 of part 100-2240 are already installed.");
    }

    @Test
    void serializedPartsNeedASerialAndCannotBeInTwoUnits() {
        f.install(TECH, exId, "200-0042|L0907").error(422, "PART_SERIAL_REQUIRED");
        post(TECH, "/api/v1/executions/" + exId + "/parts",
                Map.of("pn", "200-0042", "lot", "L0907", "serial", "SN-1", "qty", 2)).error(422, "SERIALIZED_QTY");
        f.install(TECH, exId, "200-0042|L0907|SN-1").ok();

        String other = wo.get("units").get(1).get("serial").asText();
        f.doSimpleStep(f.kitting, other);
        long otherEx = f.scan(TECH, f.harness, other).get("execution_id").asLong();
        JsonNode err = f.install(TECH, otherEx, "200-0042|L0907|SN-1").error(409, "PART_SERIAL_IN_USE");
        assertThat(err.get("message").asText()).contains(serial);
    }

    @Test
    void removedPartFreesItsQuantityAndSerialButStaysOnRecord() {
        JsonNode view = f.install(TECH, exId, "200-0042|L0907|SN-1").ok();
        long installId = view.get("parts").get(2).get("installs").get(0).get("install_id").asLong();

        post(TECH, "/api/v1/part-installs/" + installId + "/remove", Map.of("reason", " "))
                .error(422, "VALIDATION_FAILED");
        JsonNode after = post(TECH, "/api/v1/part-installs/" + installId + "/remove",
                Map.of("reason", "Wrong board scanned")).ok();
        assertThat(after.get("parts").get(2).get("installed_qty").asInt()).isZero();
        post(TECH, "/api/v1/part-installs/" + installId + "/remove", Map.of("reason", "again"))
                .error(409, "PART_ALREADY_REMOVED");

        // the same serial can now go into this (or another) unit
        f.install(TECH, exId, "200-0042|L0907|SN-1").ok();

        JsonNode parts = get(ENGINEER, "/api/v1/units/" + serial).ok().get("parts");
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0).get("removed_reason").asText()).isEqualTo("Wrong board scanned");
        assertThat(parts.get(0).get("removed_by").asText()).isEqualTo(TECH);
        assertThat(parts.get(1).has("removed_at")).isFalse();
    }

    @Test
    void partsCanOnlyBeRemovedAtTheStepThatInstalledThem() {
        JsonNode view = f.install(TECH, exId, "100-2231|L1").ok();
        long installId = view.get("parts").get(0).get("installs").get(0).get("install_id").asLong();
        // finish the step so the unit moves on to pack-out
        JsonNode ex = get(TECH, "/api/v1/executions/" + exId).ok();
        f.checkAll(TECH, ex);
        f.install(TECH, exId, "100-2240|L1").ok();
        f.install(TECH, exId, "100-2240|L1").ok();
        f.install(TECH, exId, "200-0042|L1|SN-5").ok();
        f.measure(TECH, exId, LineFixture.specId(ex, "Continuity"), 0.1).ok();
        f.complete(TECH, exId).ok();

        JsonNode err = post(TECH, "/api/v1/part-installs/" + installId + "/remove", Map.of("reason", "x"))
                .error(409, "REMOVE_NOT_AT_STEP");
        assertThat(err.get("message").asText()).contains("STN-02 Harness Install");
    }

    @Test
    void installsAreAudited() {
        JsonNode view = f.install(TECH, exId, "200-0042|L0907|SN-1").ok();
        long installId = view.get("parts").get(2).get("installs").get(0).get("install_id").asLong();

        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=part_install&entity_id=" + installId).ok();
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).get("data").asText()).contains("\"lot\":\"L0907\"", "\"part_serial\":\"SN-1\"", serial);
    }
}
