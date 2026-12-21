package com.traveler.mes.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * The OpenAPI spec the frontend client is generated from. The test also writes it to
 * {@code target/openapi.json}, which CI publishes as a build artifact.
 */
class OpenApiTest extends IntegrationTest {

    private JsonNode spec() throws Exception {
        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get("/v3/api-docs")).andReturn().getResponse();
        assertThat(res.getStatus()).as("spec is public").isEqualTo(200);
        String body = res.getContentAsString();
        Files.writeString(Path.of("target", "openapi.json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(json.readTree(body)));
        return json.readTree(body);
    }

    @Test
    void specIsPublicAndWrittenForClientGeneration() throws Exception {
        JsonNode spec = spec();
        assertThat(spec.path("openapi").asText()).startsWith("3.");
        assertThat(spec.path("info").path("title").asText()).isEqualTo("Traveler MES API");
        assertThat(spec.at("/servers/0/url").asText()).as("relative, not the generating host").isEqualTo("/");
        assertThat(Path.of("target", "openapi.json")).exists();
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/swagger-ui/index.html")).andReturn().getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void operationIdsAreUniqueAndDoNotDependOnScanOrder() throws Exception {
        List<String> ids = new ArrayList<>();
        spec().path("paths").forEach(item -> item.forEach(op -> ids.add(op.path("operationId").asText())));
        assertThat(ids).doesNotHaveDuplicates().noneMatch(id -> id.contains("_")).contains("quarantineLot", "getWorkOrder");
    }

    @Test
    void sessionUserIsNotAParameterButItsRolesArePublished() throws Exception {
        JsonNode spec = spec();
        List<String> leaked = new ArrayList<>();
        spec.path("paths").forEach(item -> item.forEach(op -> op.path("parameters").forEach(p -> {
            String name = p.path("name").asText();
            if (name.equals("actor") || name.equals("user") || name.equals("admin") || name.equals("me")) leaked.add(name);
        })));
        assertThat(leaked).isEmpty();

        JsonNode quarantine = spec.at("/paths/~1api~1v1~1lots~1{id}~1quarantine/post");
        assertThat(quarantine.path("x-roles").toString()).isEqualTo("[\"ENGINEER\"]");
        assertThat(quarantine.path("description").asText()).contains("**Roles:** ENGINEER");
    }

    @Test
    void schemasUseTheWireNamesSnakeCaseExceptTheStationPayload() throws Exception {
        JsonNode schemas = spec().path("components").path("schemas");
        assertThat(schemas.path("LotView").path("properties").has("received_date")).isTrue();
        assertThat(schemas.path("LotView").path("properties").has("receivedDate")).isFalse();
        assertThat(schemas.path("TestResultEvent").path("properties").has("eventId")).isTrue();
        assertThat(schemas.path("IngestResponse").path("properties").has("eventId")).isTrue();
        assertThat(schemas.path("TestResultView").path("properties").has("event_id")).isTrue();
    }

    @Test
    void securityMatchesTheFilterChain() throws Exception {
        JsonNode paths = spec().path("paths");
        assertThat(paths.at("/~1api~1v1~1auth~1login/post/security").toString()).isEqualTo("[]");
        assertThat(paths.at("/~1api~1v1~1auth~1csrf/get/security").toString()).isEqualTo("[]");
        assertThat(paths.at("/~1api~1v1~1test-results/post/security").toString()).isEqualTo("[{\"stationKey\":[]}]");
        assertThat(paths.at("/~1api~1v1~1lots/get/security").isMissingNode()).as("inherits global session").isTrue();
    }
}
