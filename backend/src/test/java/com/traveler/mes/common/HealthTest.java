package com.traveler.mes.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.traveler.mes.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Container probes: public, no details, and nothing else from Actuator is reachable. */
class HealthTest extends IntegrationTest {

    private MockHttpServletResponse anonymous(String path) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(path)).andReturn().getResponse();
    }

    @Test
    void probesArePublicAndUp() throws Exception {
        for (String probe : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
            MockHttpServletResponse res = anonymous(probe);
            assertThat(res.getStatus()).as(probe).isEqualTo(200);
            assertThat(json.readTree(res.getContentAsString()).get("status").asText()).as(probe).isEqualTo("UP");
        }
        // no component details (database type, disk paths) for anonymous callers
        assertThat(json.readTree(anonymous("/actuator/health/readiness").getContentAsString()).has("components")).isFalse();
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() throws Exception {
        assertThat(anonymous("/actuator/env").getStatus()).isEqualTo(401);
        assertThat(get(ADMIN, "/actuator/env").status()).isEqualTo(404);
        assertThat(get(ADMIN, "/actuator/beans").status()).isEqualTo(404);
    }
}
