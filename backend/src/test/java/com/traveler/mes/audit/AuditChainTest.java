package com.traveler.mes.audit;

import static org.assertj.core.api.Assertions.assertThat;
import com.traveler.mes.common.Nulls;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuditChainTest extends IntegrationTest {

    @BeforeEach
    void someHistory() {
        LineFixture f = LineFixture.create(this);
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(2));
        f.doSimpleStep(f.kitting, serial);
    }

    JsonNode verify() {
        return get(ENGINEER, "/api/v1/audit/verify").ok();
    }

    @Test
    void untouchedChainVerifies() {
        JsonNode report = verify();
        assertThat(report.get("valid").asBoolean()).isTrue();
        long rows = Nulls.require(jdbc.queryForObject("select count(*) from audit_log", Long.class), "row count");
        assertThat(report.get("checked").asLong()).isEqualTo(rows).isGreaterThan(10);
        assertThat(report.get("head_seq").asLong()).isEqualTo(rows);
        assertThat(report.get("unchained").asLong()).isZero();
        // each row links to the one before it
        assertThat(jdbc.queryForObject("select count(*) from audit_log a join audit_log b on b.seq = a.seq - 1 "
                + "where a.prev_hash <> b.hash", Long.class)).isZero();
    }

    @Test
    void editedRowIsDetected() {
        assertThat(jdbc.update("update audit_log set action = 'nothing_happened' where seq = 5")).isEqualTo(1);
        JsonNode report = verify();
        assertThat(report.get("valid").asBoolean()).isFalse();
        assertThat(report.get("first_break").get("seq").asLong()).isEqualTo(5);
        assertThat(report.get("first_break").get("problem").asText()).contains("changed");
    }

    @Test
    void deletedRowIsDetected() {
        jdbc.update("delete from audit_log where seq = 3");
        JsonNode report = verify();
        assertThat(report.get("valid").asBoolean()).isFalse();
        assertThat(report.get("first_break").get("seq").asLong()).isEqualTo(4);
        assertThat(report.get("first_break").get("problem").asText()).contains("missing");
    }

    @Test
    void truncatedTailIsDetected() {
        long last = Nulls.require(jdbc.queryForObject("select max(seq) from audit_log", Long.class), "max seq");
        jdbc.update("delete from audit_log where seq = ?", last);
        JsonNode report = verify();
        assertThat(report.get("valid").asBoolean()).isFalse();
        assertThat(report.get("first_break").get("problem").asText()).contains("ends before");
    }

    @Test
    void rolledBackChangesLeaveNoGapInTheChain() {
        // a rejected request (wrong station) writes nothing; the next audited change continues the chain
        post(TECH, "/api/v1/stations/999/scan", java.util.Map.of("serial", "SAT-000002")).expect(404);
        post(ENGINEER, "/api/v1/units/SAT-000002/holds", java.util.Map.of("reason", "Check")).created();
        assertThat(verify().get("valid").asBoolean()).isTrue();
    }

    @Test
    void onlyEngineersAndAdminsVerify() {
        get(TECH, "/api/v1/audit/verify").error(403, "FORBIDDEN");
    }
}
