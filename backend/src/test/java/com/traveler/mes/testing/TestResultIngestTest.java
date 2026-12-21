package com.traveler.mes.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import com.traveler.mes.common.Nulls;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Workflow 2 end to end: HTTP ingest → Kafka (embedded broker) → processing. */
class TestResultIngestTest extends IntegrationTest {
    LineFixture f;
    String serial;
    String key;
    long tvacStepId;

    @BeforeEach
    void atTvac() {
        f = LineFixture.create(this);
        long v2 = f.releaseTestRouting();
        tvacStepId = get(ADMIN, "/api/v1/routings/" + v2).ok().get("steps").get(1).get("id").asLong();
        serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        f.doSimpleStep(f.kitting, serial);
        key = f.issueKey(f.tvac);
    }

    Response send(String apiKey, Map<String, Object> payload) {
        try {
            var req = MockMvcRequestBuilders.post("/api/v1/test-results")
                    .contentType("application/json").content(Nulls.require(json.writeValueAsString(payload), "payload"));
            if (apiKey != null) req.header("X-Api-Key", apiKey);
            var res = mvc.perform(req).andReturn().getResponse();
            return new Response(res.getStatus(), json.readTree(res.getContentAsString()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    JsonNode results() {
        return get(ENGINEER, "/api/v1/units/" + serial + "/test-results").ok();
    }

    JsonNode awaitResults(int n) {
        await().atMost(Duration.ofSeconds(20)).until(() -> results().size() >= n);
        return results();
    }

    JsonNode unit() {
        return get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit");
    }

    @Test
    void passCompletesTheTestStepAndMovesTheUnitOn() {
        JsonNode ack = send(key, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).expect(202);
        assertThat(ack.get("eventId").asText()).isEqualTo("e-1");
        assertThat(ack.get("status").asText()).isEqualTo("ACCEPTED");

        JsonNode r = awaitResults(1).get(0);
        assertThat(r.get("outcome").asText()).isEqualTo("PASSED");
        assertThat(r.get("procedure").asText()).isEqualTo("rf-functional rev C");
        assertThat(r.get("equipment_firmware").asText()).isEqualTo("4.2.1");
        assertThat(unit().get("station_code").asText()).isEqualTo("STN-04");
    }

    @Test
    void firstFailAllowsOneRetestAndAPassingRetestMovesOn() {
        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);
        assertThat(awaitResults(1).get(0).get("outcome").asText()).isEqualTo("RETEST_ALLOWED");
        assertThat(unit().get("status").asText()).isEqualTo("IN_PROCESS");
        assertThat(unit().get("station_code").asText()).isEqualTo("STN-03");

        send(key, LineFixture.result("e-2", "STN-03", serial, "PASS", 2)).expect(202);
        JsonNode both = awaitResults(2);
        assertThat(both.get(1).get("outcome").asText()).isEqualTo("PASSED");
        assertThat(both).extracting(x -> x.get("result").asText()).containsExactly("FAIL", "PASS"); // both stored
        assertThat(unit().get("station_code").asText()).isEqualTo("STN-04");
        assertThat(get(ENGINEER, "/api/v1/defects").ok()).isEmpty();
    }

    @Test
    void secondFailOpensDefectAndHoldsTheUnit() {
        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);
        awaitResults(1);
        send(key, LineFixture.result("e-2", "STN-03", serial, "FAIL", 2)).expect(202);

        assertThat(awaitResults(2).get(1).get("outcome").asText()).isEqualTo("DEFECT_OPENED");
        assertThat(unit().get("status").asText()).isEqualTo("ON_HOLD");
        JsonNode defect = get(ENGINEER, "/api/v1/defects").ok().get(0);
        assertThat(defect.get("source").asText()).isEqualTo("TEST_FAIL");
        assertThat(defect.get("opened_by").asText()).isEqualTo("system");
        assertThat(defect.get("description").asText())
                .contains("rf-functional rev C failed at STN-03 (fail 2)", "tx_power 31.8 dBm (limits 32.0–34.0)");
        JsonNode steps = get(ENGINEER, "/api/v1/units/" + serial).ok().get("steps");
        assertThat(steps.get(1).get("executions").get(0).get("status").asText()).isEqualTo("FAILED");

        // further results are refused while the unit is held
        send(key, LineFixture.result("e-3", "STN-03", serial, "PASS", 3)).error(409, "UNIT_ON_HOLD");
    }

    @Test
    void stationResendingAttemptOneCannotHideRepeatedFailures() {
        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);
        awaitResults(1);
        send(key, LineFixture.result("e-2", "STN-03", serial, "FAIL", 1)).expect(202);

        assertThat(awaitResults(2).get(1).get("outcome").asText()).isEqualTo("DEFECT_OPENED");
    }

    @Test
    void stationWithZeroRetestsOpensADefectOnTheFirstFail() {
        put(ADMIN, "/api/v1/stations/" + f.tvac, Map.of("code", "STN-03", "name", "TVAC", "kind", "TEST",
                "auto_retests", 0)).ok();

        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);

        assertThat(awaitResults(1).get(0).get("outcome").asText()).isEqualTo("DEFECT_OPENED");
    }

    @Test
    void duplicateDeliveryIsHarmless() {
        send(key, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).expect(202);
        awaitResults(1);

        JsonNode dup = send(key, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).expect(200);
        assertThat(dup.get("status").asText()).isEqualTo("DUPLICATE");
        assertThat(results()).hasSize(1);
    }

    @Test
    void useAsIsOnAFailedTestMovesTheUnitPastTheTestStep() {
        put(ADMIN, "/api/v1/stations/" + f.tvac, Map.of("code", "STN-03", "name", "TVAC", "kind", "TEST",
                "auto_retests", 0)).ok();
        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);
        awaitResults(1);
        long d = get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong();

        post(ENGINEER, "/api/v1/defects/" + d + "/disposition",
                Map.of("decision", "USE_AS_IS", "notes", "Within system margin per analysis")).ok();

        assertThat(unit().get("status").asText()).isEqualTo("IN_PROCESS");
        assertThat(unit().get("station_code").asText()).isEqualTo("STN-04");
    }

    @Test
    void reworkToTheTestStepGivesAFreshRetestAllowance() {
        put(ADMIN, "/api/v1/stations/" + f.tvac, Map.of("code", "STN-03", "name", "TVAC", "kind", "TEST",
                "auto_retests", 0)).ok();
        send(key, LineFixture.result("e-1", "STN-03", serial, "FAIL", 1)).expect(202);
        awaitResults(1);
        put(ADMIN, "/api/v1/stations/" + f.tvac, Map.of("code", "STN-03", "name", "TVAC", "kind", "TEST",
                "auto_retests", 1)).ok();
        long d = get(ENGINEER, "/api/v1/defects").ok().get(0).get("id").asLong();
        post(ENGINEER, "/api/v1/defects/" + d + "/disposition",
                Map.of("decision", "REWORK", "rework_to_step_id", tvacStepId, "notes", "Reseat RF cable")).ok();

        send(key, LineFixture.result("e-2", "STN-03", serial, "FAIL", 1)).expect(202);

        assertThat(awaitResults(2).get(1).get("outcome").asText()).isEqualTo("RETEST_ALLOWED");
    }

    // ------------------------------------------------------------------ rejected at the door
    @Test
    void ingestRejectsBadKeysWrongStationsAndUnitsElsewhere() {
        send(null, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).error(401, "INVALID_API_KEY");
        send("tsk_nope", LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).error(401, "INVALID_API_KEY");
        send(key, LineFixture.result("e-1", "STN-02", serial, "PASS", 1)).error(403, "STATION_MISMATCH");
        send(key, LineFixture.result("e-1", "STN-03", "NOPE", "PASS", 1)).error(404, "UNIT_NOT_FOUND");

        String elsewhere = LineFixture.firstSerial(f.releaseWorkOrder(1)); // still at kitting
        JsonNode err = send(key, LineFixture.result("e-1", "STN-03", elsewhere, "PASS", 1))
                .error(409, "UNIT_NOT_AT_STATION");
        assertThat(err.get("message").asText()).contains("STN-01");

        Map<String, Object> v2 = LineFixture.result("e-1", "STN-03", serial, "PASS", 1);
        v2.put("schemaVersion", 2);
        send(key, v2).error(422, "UNSUPPORTED_SCHEMA_VERSION");
        Map<String, Object> noEvent = LineFixture.result("e-1", "STN-03", serial, "PASS", 1);
        noEvent.remove("eventId");
        send(key, noEvent).error(422, "VALIDATION_FAILED");
        assertThat(results()).isEmpty();
    }

    @Test
    void oversizedResultsAreRefusedBeforeTheyAreQueued() {
        Map<String, Object> tooMany = LineFixture.result("e-big", "STN-03", serial, "PASS", 1);
        tooMany.put("measurements", measurements(TestResultEvent.MAX_MEASUREMENTS + 1, "m"));
        send(key, tooMany).error(422, "VALIDATION_FAILED");

        // within every field limit, but the stored JSON would not fit test_results.payload
        Map<String, Object> tooLarge = LineFixture.result("e-big", "STN-03", serial, "PASS", 1);
        tooLarge.put("measurements", measurements(TestResultEvent.MAX_MEASUREMENTS, "m".repeat(120)));
        JsonNode err = send(key, tooLarge).error(413, "PAYLOAD_TOO_LARGE");
        assertThat(err.get("message").asText()).contains("16000");

        // same unit (same Kafka key, so in order): only this one was ever queued
        send(key, LineFixture.result("e-ok", "STN-03", serial, "PASS", 1)).expect(202);
        JsonNode r = awaitResults(1);
        assertThat(r).extracting(x -> x.get("event_id").asText()).containsExactly("e-ok");
    }

    static java.util.List<Map<String, Object>> measurements(int n, String namePrefix) {
        java.util.List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(Map.of("name", namePrefix + i, "value", 1.0, "unit", "V", "low", 0.0, "high", 2.0, "pass", true));
        }
        return list;
    }

    @Test
    void rotatingAKeyRevokesTheOldOne() {
        String rotated = f.issueKey(f.tvac);

        send(key, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).error(401, "INVALID_API_KEY");
        send(rotated, LineFixture.result("e-1", "STN-03", serial, "PASS", 1)).expect(202);

        JsonNode keys = get(ADMIN, "/api/v1/stations/" + f.tvac + "/api-keys").ok();
        assertThat(keys).extracting(k -> k.get("active").asBoolean()).containsExactly(true, false);
        assertThat(keys.get(0).has("key")).isFalse(); // never shown again
        assertThat(jdbc.queryForList("select key_hash from station_api_keys", String.class))
                .allSatisfy(h -> assertThat(h).hasSize(64).doesNotContain(rotated));

        long id = keys.get(0).get("id").asLong();
        post(ADMIN, "/api/v1/api-keys/" + id + "/revoke", null).ok();
        send(rotated, LineFixture.result("e-2", "STN-03", serial, "PASS", 1)).error(401, "INVALID_API_KEY");
    }

    @Test
    void onlyTestStationsGetKeysAndOnlyAdminsIssueThem() {
        post(ADMIN, "/api/v1/stations/" + f.harness + "/api-keys", null).error(422, "STATION_NOT_TEST");
        post(ENGINEER, "/api/v1/stations/" + f.tvac + "/api-keys", null).error(403, "FORBIDDEN");
    }
}
