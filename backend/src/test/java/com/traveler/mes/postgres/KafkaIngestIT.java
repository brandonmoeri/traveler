package com.traveler.mes.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.LineFixture;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.PostgresKafkaIT;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Workflow 2 through a real Kafka broker: station POST → topic → listener → PostgreSQL. */
class KafkaIngestIT extends PostgresKafkaIT {

    @Test
    void aStationResultIsQueuedAndAppliedThroughTheBroker() throws Exception {
        LineFixture f = LineFixture.create(this);
        f.releaseTestRouting();
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        f.doSimpleStep(f.kitting, serial);
        String key = f.issueKey(f.tvac);

        var res = mvc.perform(MockMvcRequestBuilders.post("/api/v1/test-results").header("X-Api-Key", key)
                .contentType("application/json")
                .content(Nulls.require(json.writeValueAsString(LineFixture.result("e-1", "STN-03", serial, "PASS", 1)), "payload")))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(202);

        await().atMost(Duration.ofSeconds(60)).until(() -> get(ENGINEER, "/api/v1/units/" + serial + "/test-results").ok().size() == 1);
        JsonNode result = get(ENGINEER, "/api/v1/units/" + serial + "/test-results").ok().get(0);
        assertThat(result.get("outcome").asText()).isEqualTo("PASSED");
        assertThat(get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit").get("station_code").asText())
                .isEqualTo("STN-04");
    }
}
