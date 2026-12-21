package com.traveler.mes.lot;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LotTest extends IntegrationTest {
    LineFixture f;
    JsonNode wo;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
        wo = f.releaseWorkOrder(3);
    }

    String serial(int i) {
        return wo.get("units").get(i).get("serial").asText();
    }

    long lotId(String pn, String lot) {
        for (JsonNode l : get(ENGINEER, "/api/v1/lots?pn=" + pn).ok()) {
            if (l.get("lot").asText().equals(lot)) return l.get("id").asLong();
        }
        throw new AssertionError("no lot " + lot);
    }

    long harnessExecution(String serial) {
        f.doSimpleStep(f.kitting, serial);
        return f.scan(TECH, f.harness, serial).get("execution_id").asLong();
    }

    @Test
    void receivingALotAndListingIt() {
        JsonNode lot = post(ENGINEER, "/api/v1/lots", Map.of("pn", LineFixture.CONNECTOR, "lot", "L8100",
                "supplier", "ConnectCo", "received_date", "2026-12-20")).created();
        assertThat(lot.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(lot.get("supplier").asText()).isEqualTo("ConnectCo");
        post(ENGINEER, "/api/v1/lots", Map.of("pn", LineFixture.CONNECTOR, "lot", "L8100")).error(409, "DUPLICATE");
        post(TECH, "/api/v1/lots", Map.of("pn", LineFixture.CONNECTOR, "lot", "L8101")).error(403, "FORBIDDEN");
        assertThat(get(TECH, "/api/v1/lots?pn=" + LineFixture.CONNECTOR).ok()).isNotEmpty();
    }

    @Test
    void installingFromAnUnknownLotIsRejected() {
        long ex = harnessExecution(serial(0));
        f.install(TECH, ex, LineFixture.CONNECTOR + "|L404").error(409, "LOT_UNKNOWN");
        f.install(TECH, ex, LineFixture.CONNECTOR + "|L5530").ok();
    }

    @Test
    void quarantineHoldsEveryUnitWithTheLotAndBlocksNewInstalls() {
        f.doSimpleStep(f.kitting, serial(0));
        f.doHarnessStep(serial(0), "SN-1");        // uses connector lot L5530
        long ex = harnessExecution(serial(1));    // at harness, nothing installed yet

        JsonNode res = post(ENGINEER, "/api/v1/lots/" + lotId(LineFixture.CONNECTOR, "L5530") + "/quarantine",
                Map.of("reason", "Supplier recall: plating")).ok();
        assertThat(res.get("lot").get("status").asText()).isEqualTo("QUARANTINED");
        assertThat(res.get("lot").get("quarantined_by").asText()).isEqualTo(ENGINEER);
        JsonNode trace = res.get("trace");
        assertThat(trace.get("unit_count").asInt()).isEqualTo(1);
        assertThat(trace.get("units").get(0).get("serial").asText()).isEqualTo(serial(0));
        assertThat(get(ENGINEER, "/api/v1/units/" + serial(0)).ok().get("unit").get("status").asText())
                .isEqualTo("ON_HOLD");

        JsonNode err = f.install(TECH, ex, LineFixture.CONNECTOR + "|L5530").error(409, "LOT_QUARANTINED");
        assertThat(err.get("message").asText()).contains("quarantine bin");
        f.install(TECH, ex, LineFixture.CONNECTOR + "|L6000").ok();

        post(ENGINEER, "/api/v1/lots/" + lotId(LineFixture.CONNECTOR, "L5530") + "/release",
                Map.of("reason", "Supplier cleared the lot")).ok();
        f.install(TECH, ex, LineFixture.CONNECTOR + "|L5530").ok();
        // the trace hold is not lifted by releasing the lot; it is resolved unit by unit
        assertThat(get(ENGINEER, "/api/v1/units/" + serial(0)).ok().get("unit").get("status").asText())
                .isEqualTo("ON_HOLD");
    }

    @Test
    void quarantineWithoutTraceOrWithNoAffectedUnitsHoldsNothing() {
        JsonNode noTrace = post(ENGINEER, "/api/v1/lots/" + lotId(LineFixture.HARNESS, "L9000") + "/quarantine",
                Map.of("reason", "Paperwork missing", "start_trace", false)).ok();
        assertThat(noTrace.has("trace")).isFalse();

        JsonNode none = post(ENGINEER, "/api/v1/lots/" + lotId(LineFixture.HARNESS, "L6000") + "/quarantine",
                Map.of("reason", "Suspect")).ok();
        assertThat(none.has("trace")).isFalse();
        post(ENGINEER, "/api/v1/lots/" + lotId(LineFixture.HARNESS, "L6000") + "/quarantine",
                Map.of("reason", "again")).error(409, "LOT_ALREADY_QUARANTINED");
    }
}
