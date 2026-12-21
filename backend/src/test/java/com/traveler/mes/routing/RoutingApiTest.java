package com.traveler.mes.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoutingApiTest extends IntegrationTest {
    LineFixture f;

    @BeforeEach
    void line() {
        f = LineFixture.create(this);
    }

    @Test
    void releasedRoutingHasOrderedStepsWithChecklistPartsAndSpecs() {
        JsonNode r = get(ENGINEER, "/api/v1/routings/" + f.routingId).ok();

        assertThat(r.get("status").asText()).isEqualTo("RELEASED");
        assertThat(r.get("version").asInt()).isEqualTo(1);
        assertThat(r.get("released_at").isNull()).isFalse();
        JsonNode steps = r.get("steps");
        assertThat(steps).hasSize(3);
        assertThat(steps.get(0).get("seq").asInt()).isEqualTo(1);
        assertThat(steps.get(1).get("station_code").asText()).isEqualTo("STN-02");
        assertThat(steps.get(1).get("checklist")).hasSize(2);
        assertThat(steps.get(1).get("checklist").get(1).get("required").asBoolean()).isFalse();
        assertThat(steps.get(1).get("parts")).hasSize(3);
        assertThat(steps.get(1).get("measurements").get(0).get("max").asDouble()).isEqualTo(1.0);
        assertThat(steps.get(1).get("measurements").get(0).get("warn_max").asDouble()).isEqualTo(0.8);
        assertThat(r.get("max_rework_loops").asInt()).isEqualTo(3);
    }

    @Test
    void releasedRoutingCannotBeEdited() {
        put(ADMIN, "/api/v1/routings/" + f.routingId, Map.of("steps", f.defaultSteps()))
                .error(409, "ROUTING_NOT_DRAFT");
        post(ADMIN, "/api/v1/routings/" + f.routingId + "/release", null).error(409, "ROUTING_NOT_DRAFT");
    }

    @Test
    void newVersionCopiesStepsAndReleasingItObsoletesThePrevious() {
        JsonNode v2 = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created();
        assertThat(v2.get("version").asInt()).isEqualTo(2);
        assertThat(v2.get("status").asText()).isEqualTo("DRAFT");
        assertThat(v2.get("steps")).hasSize(3);
        assertThat(v2.get("steps").get(1).get("parts")).hasSize(3);
        assertThat(v2.get("steps").get(1).get("measurements").get(0).get("warn_max").asDouble()).isEqualTo(0.8);
        // copies are new rows, not shared with v1
        assertThat(v2.get("steps").get(0).get("id").asLong())
                .isNotEqualTo(get(ADMIN, "/api/v1/routings/" + f.routingId).ok().get("steps").get(0).get("id").asLong());

        // only one draft per product at a time
        post(ADMIN, "/api/v1/routings", Map.of("product_id", f.productId)).error(409, "DRAFT_EXISTS");

        post(ADMIN, "/api/v1/routings/" + v2.get("id").asLong() + "/release", null).ok();

        assertThat(get(ADMIN, "/api/v1/routings/" + f.routingId).ok().get("status").asText()).isEqualTo("OBSOLETE");
        JsonNode list = get(ENGINEER, "/api/v1/routings?product_id=" + f.productId).ok();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("version").asInt()).isEqualTo(2);
    }

    @Test
    void draftUpdateReplacesSteps() {
        long draft = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        JsonNode r = put(ADMIN, "/api/v1/routings/" + draft, Map.of("steps", List.of(
                LineFixture.step(f.packout, "Pack only", false, List.of(), List.of(), List.of())))).ok();

        assertThat(r.get("steps")).hasSize(1);
        assertThat(r.get("steps").get(0).get("name").asText()).isEqualTo("Pack only");
    }

    @Test
    void releasingAnEmptyRoutingIsRejected() {
        long draft = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        put(ADMIN, "/api/v1/routings/" + draft, Map.of("steps", List.of())).ok();

        post(ADMIN, "/api/v1/routings/" + draft + "/release", null).error(422, "ROUTING_EMPTY");
    }

    @Test
    void testFlagMustMatchStationKind() {
        long draft = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();

        put(ADMIN, "/api/v1/routings/" + draft, Map.of("steps", List.of(
                LineFixture.step(f.harness, "Not a test station", true, List.of(), List.of(), List.of()))))
                .error(422, "TEST_STEP_STATION_MISMATCH");
        put(ADMIN, "/api/v1/routings/" + draft, Map.of("steps", List.of(
                LineFixture.step(f.tvac, "TVAC not flagged", false, List.of(), List.of(), List.of()))))
                .error(422, "TEST_STEP_STATION_MISMATCH");
        put(ADMIN, "/api/v1/routings/" + draft, Map.of("steps", List.of(
                LineFixture.step(f.tvac, "TVAC", true, List.of(), List.of(), List.of())))).ok();
    }

    @Test
    void invalidStepContentIsRejected() {
        long draft = post(ADMIN, "/api/v1/routings/" + f.routingId + "/new-version", null).created().get("id").asLong();
        String path = "/api/v1/routings/" + draft;

        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(), List.of(),
                List.of(Map.of("name", "Bad", "min", 5.0, "max", 1.0)))))).error(422, "INVALID_LIMITS");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(), List.of(),
                List.of(Map.of("name", "Warn outside hard", "min", 0.0, "max", 1.0, "warn_max", 1.5))))))
                .error(422, "INVALID_LIMITS");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(), List.of(),
                List.of(Map.of("name", "Warn inverted", "warn_min", 0.6, "warn_max", 0.4)))))).error(422, "INVALID_LIMITS");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(),
                List.of(Map.of("part_number_id", 9999, "qty", 1)), List.of())))).error(422, "PART_NUMBER_NOT_FOUND");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(),
                List.of(Map.of("part_number_id", f.harnessPn, "qty", 1), Map.of("part_number_id", f.harnessPn, "qty", 1)),
                List.of())))).error(422, "DUPLICATE_PART_REQ");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(f.harness, "x", false, List.of(),
                List.of(Map.of("part_number_id", f.harnessPn, "qty", 0)), List.of())))).error(422, "VALIDATION_FAILED");
        put(ADMIN, path, Map.of("steps", List.of(LineFixture.step(9999, "x", false, List.of(), List.of(), List.of()))))
                .error(422, "STATION_NOT_FOUND");
    }

    @Test
    void onlyAdminsChangeRoutings() {
        post(ENGINEER, "/api/v1/routings/" + f.routingId + "/new-version", null).error(403, "FORBIDDEN");
        get(TECH, "/api/v1/routings").error(403, "FORBIDDEN");
    }

    @Test
    void releaseIsAudited() {
        JsonNode audit = get(ENGINEER, "/api/v1/audit?entity_type=routing&entity_id=" + f.routingId).ok();
        assertThat(audit).extracting(a -> a.get("action").asText())
                .containsExactly("draft_created", "draft_updated", "released");
        assertThat(audit.get(2).get("actor").asText()).isEqualTo(ADMIN);
    }
}
