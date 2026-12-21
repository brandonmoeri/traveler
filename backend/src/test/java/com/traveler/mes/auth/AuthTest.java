package com.traveler.mes.auth;

import static org.assertj.core.api.Assertions.assertThat;
import com.traveler.mes.common.Nulls;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** The real browser flow: CSRF cookie, login, session cookie, logout. No test shortcuts for the principal. */
class AuthTest extends IntegrationTest {

    private Cookie csrfCookie() throws Exception {
        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get("/api/v1/auth/csrf")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        Cookie c = res.getCookie("XSRF-TOKEN");
        assertThat(c).isNotNull();
        assertThat(json.readTree(res.getContentAsString()).get("header_name").asText()).isEqualTo("X-XSRF-TOKEN");
        return c;
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder req, Cookie csrf) {
        return req.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue());
    }

    private MvcResult login(String username, String password, Cookie csrf) throws Exception {
        return mvc.perform(withCsrf(MockMvcRequestBuilders.post("/api/v1/auth/login"), csrf).contentType("application/json")
                .content(Nulls.require(json.writeValueAsString(Map.of("username", username, "password", password)), "body")))
                .andReturn();
    }

    @Test
    void loginGivesASessionThatIdentifiesTheUserUntilLogout() throws Exception {
        Cookie csrf = csrfCookie();
        MvcResult res = login(TECH, PASSWORD, csrf);
        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        JsonNode me = json.readTree(res.getResponse().getContentAsString());
        assertThat(me.get("username").asText()).isEqualTo(TECH);
        assertThat(me.get("role").asText()).isEqualTo("TECHNICIAN");
        if (!(res.getRequest().getSession(false) instanceof MockHttpSession session)) {
            throw new AssertionError("login did not create a session");
        }

        MockHttpServletResponse who = mvc.perform(MockMvcRequestBuilders.get("/api/v1/auth/me").session(session)).andReturn().getResponse();
        assertThat(who.getStatus()).isEqualTo(200);
        assertThat(json.readTree(who.getContentAsString()).get("username").asText()).isEqualTo(TECH);

        // role checks use the session user: a technician cannot create stations
        int forbidden = mvc.perform(withCsrf(MockMvcRequestBuilders.post("/api/v1/stations"), csrf).session(session)
                .contentType("application/json").content("{\"code\":\"X\",\"name\":\"X\",\"kind\":\"ASSEMBLY\"}"))
                .andReturn().getResponse().getStatus();
        assertThat(forbidden).isEqualTo(403);

        assertThat(mvc.perform(withCsrf(MockMvcRequestBuilders.post("/api/v1/auth/logout"), csrf).session(session))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(mvc.perform(MockMvcRequestBuilders.get("/api/v1/auth/me").session(session)).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void wrongPasswordUnknownUserAndInactiveUserAllFailTheSameWay() throws Exception {
        Cookie csrf = csrfCookie();
        for (String[] attempt : new String[][] {{TECH, "nope-nope-nope"}, {"ghost", PASSWORD}}) {
            MockHttpServletResponse res = login(attempt[0], attempt[1], csrf).getResponse();
            assertThat(res.getStatus()).isEqualTo(401);
            assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        }
        User u = users.findByUsername(TECH).orElseThrow();
        u.setActive(false);
        users.save(u);
        assertThat(login(TECH, PASSWORD, csrf).getResponse().getStatus()).isEqualTo(401);
    }

    // ------------------------------------------------------------------ lockout (decision #6)
    private int loginStatus(String username, String password, Cookie csrf) throws Exception {
        return login(username, password, csrf).getResponse().getStatus();
    }

    @Test
    void fiveFailuresInARowLockTheUserForFifteenMinutes() throws Exception {
        Cookie csrf = csrfCookie();
        for (int i = 0; i < 5; i++) assertThat(loginStatus(TECH, "nope-nope-nope", csrf)).isEqualTo(401);

        MockHttpServletResponse locked = login(TECH, PASSWORD, csrf).getResponse(); // right password, still refused
        assertThat(locked.getStatus()).isEqualTo(429);
        JsonNode err = json.readTree(locked.getContentAsString());
        assertThat(err.get("code").asText()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(err.get("message").asText()).contains("15 minutes");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_type = 'user' and action = 'locked'",
                Long.class)).isEqualTo(1);
        assertThat(loginStatus(TECH2, PASSWORD, csrf)).isEqualTo(200); // only that username

        clock.advance(java.time.Duration.ofMinutes(14));
        assertThat(loginStatus(TECH, PASSWORD, csrf)).isEqualTo(429);
        clock.advance(java.time.Duration.ofMinutes(1));
        assertThat(loginStatus(TECH, PASSWORD, csrf)).isEqualTo(200);
    }

    @Test
    void aSuccessfulSignInResetsTheCount() throws Exception {
        Cookie csrf = csrfCookie();
        for (int i = 0; i < 4; i++) loginStatus(TECH, "nope-nope-nope", csrf);
        assertThat(loginStatus(TECH, PASSWORD, csrf)).isEqualTo(200);
        for (int i = 0; i < 4; i++) assertThat(loginStatus(TECH, "nope-nope-nope", csrf)).isEqualTo(401);
        assertThat(loginStatus(TECH, PASSWORD, csrf)).isEqualTo(200);
    }

    @Test
    void anAdminPasswordResetUnlocks() throws Exception {
        Cookie csrf = csrfCookie();
        for (int i = 0; i < 5; i++) loginStatus(TECH, "nope-nope-nope", csrf);
        long id = users.findByUsername(TECH).orElseThrow().getId();
        JsonNode listed = get(ADMIN, "/api/v1/users").ok();
        assertThat(listed).filteredOn(u -> u.get("id").asLong() == id).first()
                .satisfies(u -> assertThat(u.has("locked_until")).isTrue());

        JsonNode reset = post(ADMIN, "/api/v1/users/" + id + "/password", Map.of("password", "fresh-pass-1")).ok();
        assertThat(reset.has("locked_until")).isFalse();
        assertThat(loginStatus(TECH, "fresh-pass-1", csrf)).isEqualTo(200);
    }

    @Test
    void unknownUsernamesAreNeverLockedOrRevealed() throws Exception {
        Cookie csrf = csrfCookie();
        for (int i = 0; i < 7; i++) {
            MockHttpServletResponse res = login("ghost", PASSWORD, csrf).getResponse();
            assertThat(res.getStatus()).isEqualTo(401);
            assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        }
    }

    @Test
    void writesWithoutACsrfTokenAreRefused() throws Exception {
        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/login").contentType("application/json")
                .content("{\"username\":\"tech1\",\"password\":\"" + PASSWORD + "\"}")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isEqualTo("FORBIDDEN");
    }

    @Test
    void requestsWithoutASessionAreUnauthenticated() throws Exception {
        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get("/api/v1/work-orders")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isEqualTo("UNAUTHENTICATED");
    }

    @Test
    void adminManagesUsersAndPasswords() throws Exception {
        JsonNode created = post(ADMIN, "/api/v1/users", Map.of("username", "jruiz", "display_name", "J. Ruiz",
                "role", "TECHNICIAN", "badge_id", "B-0042", "password", "first-pass-1")).created();
        assertThat(created.get("has_password").asBoolean()).isTrue();
        assertThat(created.has("password_hash")).isFalse();
        long id = created.get("id").asLong();

        post(ADMIN, "/api/v1/users", Map.of("username", "short", "display_name", "S", "role", "TECHNICIAN",
                "password", "1234567")).error(422, "VALIDATION_FAILED");
        post(ENGINEER, "/api/v1/users", Map.of()).error(403, "FORBIDDEN");
        put(ADMIN, "/api/v1/users/" + users.findByUsername(ADMIN).orElseThrow().getId(),
                Map.of("display_name", "Me", "role", "ENGINEER", "active", true)).error(409, "SELF_LOCKOUT");

        Cookie csrf = csrfCookie();
        assertThat(login("jruiz", "first-pass-1", csrf).getResponse().getStatus()).isEqualTo(200);
        post(ADMIN, "/api/v1/users/" + id + "/password", Map.of("password", "second-pass-2")).ok();
        assertThat(login("jruiz", "first-pass-1", csrf).getResponse().getStatus()).isEqualTo(401);
        assertThat(login("jruiz", "second-pass-2", csrf).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void usersChangeTheirOwnPasswordWithTheCurrentOne() throws Exception {
        post(TECH, "/api/v1/auth/password", Map.of("current_password", "wrong-one-1", "new_password", "new-pass-123"))
                .error(401, "INVALID_CREDENTIALS");
        post(TECH, "/api/v1/auth/password", Map.of("current_password", PASSWORD, "new_password", "new-pass-123"))
                .expect(204);
        assertThat(login(TECH, "new-pass-123", csrfCookie()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void stationApiKeyEndpointNeedsNoSessionOrCsrf() throws Exception {
        // reaches the controller (401 for the missing key), rather than being stopped by session or CSRF checks
        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.post("/api/v1/test-results").contentType("application/json")
                .content("{}")).andReturn().getResponse();
        assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isNotEqualTo("FORBIDDEN");
    }
}
