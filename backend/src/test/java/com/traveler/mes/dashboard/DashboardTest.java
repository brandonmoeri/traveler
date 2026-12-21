package com.traveler.mes.dashboard;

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

class DashboardTest extends IntegrationTest {
    LineFixture f;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
    }

    JsonNode dashboard() {
        return get(ENGINEER, "/api/v1/dashboard/line").ok();
    }

    static JsonNode station(JsonNode d, String code) {
        for (JsonNode s : d.get("stations")) if (s.get("code").asText().equals(code)) return s;
        throw new AssertionError("no station " + code);
    }

    @Test
    void wipPerStationWithHoldsQueueAgeAndBottleneck() {
        JsonNode units = f.releaseWorkOrder(4).get("units");
        String u1 = units.get(0).get("serial").asText(), u2 = units.get(1).get("serial").asText(),
                u3 = units.get(2).get("serial").asText();
        clock.set(T0.plusSeconds(600));
        f.doSimpleStep(f.kitting, u1);                                   // → queued at harness since T0+10m
        f.scan(TECH, f.kitting, u2);                                     // in process at kitting
        post(ENGINEER, "/api/v1/units/" + u3 + "/holds", Map.of("reason", "Check kit")).created();
        clock.set(T0.plusSeconds(900));

        JsonNode d = dashboard();
        JsonNode kit = station(d, "STN-01");
        assertThat(kit.get("waiting").asInt()).isEqualTo(1);             // u4
        assertThat(kit.get("in_work").asInt()).isEqualTo(1);             // u2
        assertThat(kit.get("on_hold").asInt()).isEqualTo(1);             // u3
        assertThat(kit.get("oldest_age_seconds").asLong()).isEqualTo(900);
        assertThat(kit.get("bottleneck").asBoolean()).isTrue();
        JsonNode harness = station(d, "STN-02");
        assertThat(harness.get("waiting").asInt()).isEqualTo(1);
        assertThat(harness.get("in_work").asInt()).isZero();
        assertThat(harness.get("oldest_age_seconds").asLong()).isEqualTo(300);
        assertThat(harness.get("bottleneck").asBoolean()).isFalse();
        assertThat(station(d, "STN-04").has("oldest_age_seconds")).isFalse();

        JsonNode t = d.get("totals");
        assertThat(t.get("wip").asInt()).isEqualTo(4);
        assertThat(t.get("on_hold").asInt()).isEqualTo(1);
        assertThat(t.get("completed_today").asInt()).isZero();
        assertThat(d.get("day_start").asText()).isEqualTo("2026-12-21T00:00:00Z");
    }

    @Test
    void completedTodayAndOpenDefects() {
        JsonNode units = f.releaseWorkOrder(2).get("units");
        String u1 = units.get(0).get("serial").asText();
        f.doSimpleStep(f.kitting, u1);
        f.doHarnessStep(u1, "SN-1");
        f.doSimpleStep(f.packout, u1);
        post(TECH, "/api/v1/units/" + units.get(1).get("serial").asText() + "/defects",
                Map.of("category", "Damaged part", "description", "Bent pin")).created();

        JsonNode t = dashboard().get("totals");
        assertThat(t.get("completed_today").asInt()).isEqualTo(1);
        assertThat(t.get("open_defects").asInt()).isEqualTo(1);
        assertThat(t.get("wip").asInt()).isEqualTo(1);
    }

    @Test
    void firstPassYieldCountsOnlyTheFirstResultPerUnitAndStep() {
        f.releaseTestRouting();
        JsonNode units = f.releaseWorkOrder(2).get("units");
        String a = units.get(0).get("serial").asText(), b = units.get(1).get("serial").asText();
        String key = f.issueKey(f.tvac);
        f.doSimpleStep(f.kitting, a);
        f.doSimpleStep(f.kitting, b);

        ingest(key, LineFixture.result("e-1", "STN-03", a, "FAIL", 1));
        awaitResults(1);
        ingest(key, LineFixture.result("e-2", "STN-03", a, "PASS", 2));   // retest passes: still a first-pass miss
        ingest(key, LineFixture.result("e-3", "STN-03", b, "PASS", 1));
        awaitResults(3);

        JsonNode fpy = dashboard().get("fpy");
        assertThat(fpy).hasSize(1);
        assertThat(fpy.get(0).get("code").asText()).isEqualTo("STN-03");
        assertThat(fpy.get(0).get("first_results").asInt()).isEqualTo(2);
        assertThat(fpy.get(0).get("first_passes").asInt()).isEqualTo(1);
        assertThat(fpy.get(0).get("fpy_percent").asDouble()).isEqualTo(50.0);
    }

    @Test
    void onlyEngineersAndAdminsSeeTheDashboard() {
        Response tech = get(TECH, "/api/v1/dashboard/line");
        assertThat(tech.status()).isEqualTo(403);
        assertThat(tech.body().get("code").asText()).isEqualTo("FORBIDDEN");

        assertThat(get(ENGINEER, "/api/v1/dashboard/line").status()).isEqualTo(200);
        assertThat(get(ADMIN, "/api/v1/dashboard/line").status()).isEqualTo(200);
    }

    private void ingest(String key, Map<String, Object> payload) {
        try {
            int status = mvc.perform(MockMvcRequestBuilders.post("/api/v1/test-results").header("X-Api-Key", key)
                    .contentType("application/json").content(Nulls.require(json.writeValueAsString(payload), "payload")))
                    .andReturn().getResponse().getStatus();
            assertThat(status).isEqualTo(202);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private void awaitResults(int n) {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Nulls.require(jdbc.queryForObject("select count(*) from test_results", Long.class), "count") >= n);
    }
}
