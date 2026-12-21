package com.traveler.mes.auth;

import com.traveler.mes.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ActorTest extends IntegrationTest {

    @Test
    void missingOrUnknownUserIsUnauthenticated() {
        get(null, "/api/v1/stations").error(401, "UNAUTHENTICATED");
        get("nobody", "/api/v1/stations").error(401, "UNAUTHENTICATED");
    }

    @Test
    void inactiveUserIsUnauthenticated() {
        User u = users.findByUsername(TECH).orElseThrow();
        u.setActive(false);
        users.save(u);

        get(TECH, "/api/v1/stations").error(401, "UNAUTHENTICATED");
    }

    @Test
    void wrongRoleIsForbidden() {
        post(TECH, "/api/v1/stations", Map.of("code", "STN-99", "name", "X", "kind", "ASSEMBLY"))
                .error(403, "FORBIDDEN");
    }

    @Test
    void duplicateReferenceDataIsRejected() {
        post(ADMIN, "/api/v1/stations", Map.of("code", "STN-01", "name", "Kit", "kind", "KITTING")).created();
        post(ADMIN, "/api/v1/stations", Map.of("code", "STN-01", "name", "Kit", "kind", "KITTING"))
                .error(409, "DUPLICATE");
        post(ADMIN, "/api/v1/part-numbers", Map.of("pn", "A|B", "description", "pipe", "tracking", "LOT"))
                .error(422, "VALIDATION_FAILED");
    }
}
