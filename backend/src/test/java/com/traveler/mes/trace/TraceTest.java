package com.traveler.mes.trace;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Workflow 4. Four units built through harness install, all with connector lot L5530:
 * u1 complete, u2 and u3 waiting at pack-out, u4 had its connectors from L5530 removed and replaced.
 * A fifth unit (u5) never reached harness install.
 */
class TraceTest extends IntegrationTest {
    LineFixture f;
    String u1, u2, u3, u4, u5;

    @BeforeEach
    void build() {
        f = LineFixture.create(this);
        JsonNode units = f.releaseWorkOrder(5).get("units");
        u1 = units.get(0).get("serial").asText();
        u2 = units.get(1).get("serial").asText();
        u3 = units.get(2).get("serial").asText();
        u4 = units.get(3).get("serial").asText();
        u5 = units.get(4).get("serial").asText();
        for (String s : List.of(u1, u2, u3)) {
            f.doSimpleStep(f.kitting, s);
            f.doHarnessStep(s, "SN-" + s);
        }
        f.doSimpleStep(f.packout, u1);

        // u4: connectors from L5530 scanned, then removed and replaced with L6000
        f.doSimpleStep(f.kitting, u4);
        JsonNode ex = f.scan(TECH, f.harness, u4);
        long id = ex.get("execution_id").asLong();
        JsonNode v = f.install(TECH, id, "100-2240|L5530").ok();
        long wrong = v.get("parts").get(1).get("installs").get(0).get("install_id").asLong();
        post(TECH, "/api/v1/part-installs/" + wrong + "/remove", Map.of("reason", "Wrong lot")).ok();
        f.install(TECH, id, "100-2240|L6000").ok();
    }

    JsonNode search() {
        return get(ENGINEER, "/api/v1/trace?pn=100-2240&lot=L5530").ok();
    }

    Response hold(Map<String, Object> body) {
        return post(ENGINEER, "/api/v1/trace/holds", body);
    }

    String status(String serial) {
        return get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit").get("status").asText();
    }

    @Test
    void searchListsEveryUnitThatEverHeldTheLotWithStatusAndLocation() {
        JsonNode r = search();

        assertThat(r.get("unit_count").asInt()).isEqualTo(4);
        assertThat(r.get("units")).extracting(u -> u.get("serial").asText()).containsExactly(u1, u2, u3, u4);
        JsonNode first = r.get("units").get(0);
        assertThat(first.get("status").asText()).isEqualTo("COMPLETE");
        assertThat(first.get("active_qty").asInt()).isEqualTo(2);
        JsonNode atPack = r.get("units").get(1);
        assertThat(atPack.get("station_code").asText()).isEqualTo("STN-04");
        JsonNode removed = r.get("units").get(3);
        assertThat(removed.get("contains_now").asBoolean()).isFalse();
        assertThat(removed.get("removed_qty").asInt()).isEqualTo(1);

        get(ENGINEER, "/api/v1/trace?pn=999&lot=L1").error(404, "PART_NUMBER_NOT_FOUND");
        assertThat(get(ENGINEER, "/api/v1/trace?pn=100-2240&lot=NOPE").ok().get("units")).isEmpty();
    }

    @Test
    void bulkHoldByDefaultTakesUnitsThatStillContainTheLotAndAreNotComplete() {
        JsonNode t = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "Supplier NCR 4471")).created();

        assertThat(t.get("trace_number").asText()).isEqualTo("T-00001");
        assertThat(t.get("units")).extracting(u -> u.get("serial").asText()).containsExactly(u2, u3);
        assertThat(status(u2)).isEqualTo("ON_HOLD");
        assertThat(status(u1)).isEqualTo("COMPLETE");
        assertThat(status(u4)).isEqualTo("IN_PROCESS");
        assertThat(search().get("units").get(1).get("on_trace_hold").asBoolean()).isTrue();
        JsonNode blocked = post(TECH, "/api/v1/stations/" + f.packout + "/scan", Map.of("serial", u2))
                .error(409, "UNIT_ON_HOLD");
        assertThat(blocked.get("details").get(0).asText()).contains("T-00001", "Supplier NCR 4471");
    }

    @Test
    void includeCompleteAlsoHoldsFinishedUnits() {
        JsonNode t = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r", "include_complete", true)).created();
        assertThat(t.get("units")).extracting(u -> u.get("serial").asText()).containsExactly(u1, u2, u3);
    }

    @Test
    void engineerCanHoldExactlyTheUnitsTheySelected() {
        JsonNode t = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r", "serials", List.of(u1, u3))).created();
        assertThat(t.get("units")).extracting(u -> u.get("serial").asText()).containsExactly(u1, u3);
        assertThat(t.get("unit_count").asInt()).isEqualTo(2);

        JsonNode err = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r", "serials", List.of(u2, u5)))
                .error(422, "NOT_IN_TRACE");
        assertThat(err.get("details")).extracting(n -> n.asText()).containsExactly(u5);
        hold(Map.of("pn", "100-2240", "lot", "NOPE", "reason", "r")).error(422, "NOTHING_TO_HOLD");
        post(TECH, "/api/v1/trace/holds", Map.of("pn", "100-2240", "lot", "L5530", "reason", "r")).error(403, "FORBIDDEN");
    }

    @Test
    void traceHoldClearsOnlyThroughItsTrace() {
        JsonNode t = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r")).created();
        long holdId = t.get("units").get(0).get("hold_id").asLong();
        long traceId = t.get("id").asLong();

        JsonNode err = post(ENGINEER, "/api/v1/holds/" + holdId + "/release", Map.of("notes", "n"))
                .error(409, "HOLD_TYPE_MISMATCH");
        assertThat(err.get("message").asText()).contains("T-00001");

        JsonNode after = post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u2 + "/resolve",
                Map.of("outcome", "CLEARED", "notes", "X-ray shows good crimp")).ok();
        assertThat(after.get("units").get(0).get("outcome").asText()).isEqualTo("CLEARED");
        assertThat(after.get("units").get(0).get("decided_by").asText()).isEqualTo(ENGINEER);
        assertThat(after.get("status").asText()).isEqualTo("OPEN");
        assertThat(status(u2)).isEqualTo("IN_PROCESS");
        f.doSimpleStep(f.packout, u2);

        post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u2 + "/resolve",
                Map.of("outcome", "AFFECTED", "notes", "again")).error(409, "TRACE_UNIT_RESOLVED");
        post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u1 + "/resolve",
                Map.of("outcome", "CLEARED", "notes", "n")).error(404, "UNIT_NOT_IN_TRACE");
    }

    @Test
    void affectedUnitGetsADefectAndStaysOnHoldUntilDispositioned() {
        JsonNode t = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r")).created();
        long traceId = t.get("id").asLong();

        JsonNode after = post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u3 + "/resolve",
                Map.of("outcome", "AFFECTED", "notes", "Cracked housing")).ok();
        JsonNode row = after.get("units").get(1);
        assertThat(row.get("defect_number").asText()).isEqualTo("D-00001");
        assertThat(row.get("hold_active").asBoolean()).isFalse();
        assertThat(status(u3)).isEqualTo("ON_HOLD"); // now on the defect hold

        JsonNode defect = get(ENGINEER, "/api/v1/defects").ok().get(0);
        assertThat(defect.get("source").asText()).isEqualTo("TRACE");
        assertThat(defect.get("description").asText()).contains("100-2240 lot L5530", "T-00001", "Cracked housing");

        // the unit had never left hold: no status flip-flop in its history
        long unitId = get(ENGINEER, "/api/v1/units/" + u3).ok().get("unit").get("id").asLong();
        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=unit&entity_id=" + unitId).ok();
        assertThat(audit).filteredOn(a -> a.get("action").asText().equals("status_changed")
                && a.get("data").asText().contains("\"from\":\"ON_HOLD\"")).isEmpty();

        post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u2 + "/resolve",
                Map.of("outcome", "CLEARED", "notes", "ok")).ok();
        assertThat(get(ENGINEER, "/api/v1/trace/actions/" + traceId).ok().get("status").asText()).isEqualTo("CLOSED");
    }

    @Test
    void unitWithDefectAndTraceHoldsMovesOnlyWhenBothClear() {
        post(TECH, "/api/v1/units/" + u2 + "/defects", Map.of("description", "Loose screw")).created();
        long traceId = hold(Map.of("pn", "100-2240", "lot", "L5530", "reason", "r", "serials", List.of(u2)))
                .created().get("id").asLong();
        long defectId = get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong();

        post(ENGINEER, "/api/v1/defects/" + defectId + "/disposition",
                Map.of("decision", "USE_AS_IS", "notes", "Re-torqued")).ok();
        assertThat(status(u2)).isEqualTo("ON_HOLD");
        assertThat(get(ENGINEER, "/api/v1/defects/" + defectId).ok().get("active_holds")).hasSize(1);

        post(ENGINEER, "/api/v1/trace/actions/" + traceId + "/units/" + u2 + "/resolve",
                Map.of("outcome", "CLEARED", "notes", "ok")).ok();
        assertThat(status(u2)).isEqualTo("IN_PROCESS");
    }
}
