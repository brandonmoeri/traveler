package com.traveler.mes;

import com.traveler.mes.common.Nulls;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import com.traveler.mes.auth.UserRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Full-stack tests: real Spring context, MockMvc, H2 in PostgreSQL mode with the Flyway schema, and an
 * in-JVM Kafka broker for test-result ingest.
 * Each test starts from an empty database (reference data and users re-created).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1)
@Import(IntegrationTest.ClockConfig.class)
public abstract class IntegrationTest {
    /** Monday of ISO week 52, 2026. */
    public static final Instant T0 = Instant.parse("2026-12-21T08:00:00Z");

    public static final String ADMIN = "admin1";
    public static final String ENGINEER = "eng1";
    public static final String TECH = "tech1";
    public static final String TECH2 = "tech2";

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(T0);
        }
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;
    @Autowired protected MutableClock clock;

    /** Password of every test user (see {@link #resetDatabase}). */
    public static final String PASSWORD = "correct-horse-1";
    private static final String TEST_CSRF = "test-csrf-token";
    private static String passwordHash; // bcrypt is slow on purpose: hash once per JVM

    @Autowired protected PasswordEncoder passwordEncoder;

    private static final List<String> KEEP = List.of("flyway_schema_history", "serial_counters", "audit_chain_head", "lines");

    @BeforeEach
    void resetDatabase() {
        clock.set(T0);
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        for (String table : jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'", String.class)) {
            if (!KEEP.contains(table)) jdbc.execute("TRUNCATE TABLE " + table + " RESTART IDENTITY");
        }
        for (String seq : jdbc.queryForList("select sequence_name from information_schema.sequences "
                + "where sequence_schema = 'public' and sequence_name like 'unit_serial_p%'", String.class)) {
            jdbc.execute("DROP SEQUENCE " + seq);
        }
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        jdbc.update("update serial_counters set next_value = 1");
        jdbc.update("update audit_chain_head set last_seq = 0, last_hash = ?", "0".repeat(64));
        if (passwordHash == null) passwordHash = passwordEncoder.encode(PASSWORD);
        user(ADMIN, Role.ADMIN);
        user(ENGINEER, Role.ENGINEER);
        user(TECH, Role.TECHNICIAN);
        user(TECH2, Role.TECHNICIAN);
    }

    private void user(String username, Role role) {
        User u = new User(username, username.toUpperCase(), role);
        u.setPasswordHash(passwordHash);
        users.save(u);
    }

    // ------------------------------------------------------------------ HTTP helpers
    protected Response get(String as, String path) {
        return send(as, MockMvcRequestBuilders.get(Nulls.require(path, "path")), null);
    }

    protected Response post(String as, String path, Object body) {
        return send(as, MockMvcRequestBuilders.post(Nulls.require(path, "path")), body);
    }

    protected Response put(String as, String path, Object body) {
        return send(as, MockMvcRequestBuilders.put(Nulls.require(path, "path")), body);
    }

    private Response send(String as, MockHttpServletRequestBuilder req, Object body) {
        try {
            // Signed in as this user (session auth). CSRF the way the SPA does it: XSRF-TOKEN cookie echoed
            // in the X-XSRF-TOKEN header. (Spring's csrf() test helper would swap the shared filter's token
            // repository for the rest of the JVM, hiding the real cookie behaviour from AuthTest.)
            if (as != null) req.with(Nulls.require(SecurityMockMvcRequestPostProcessors.user(as), "user"));
            req.cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", TEST_CSRF)).header("X-XSRF-TOKEN", TEST_CSRF);
            if (body != null) req.contentType("application/json").content(Nulls.require(json.writeValueAsString(body), "body"));
            MockHttpServletResponse res = mvc.perform(req).andReturn().getResponse();
            String text = res.getContentAsString();
            return new Response(res.getStatus(), text.isEmpty() ? json.nullNode() : json.readTree(text));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** HTTP status + parsed JSON body. {@code ok()}, {@code created()}, {@code error()} assert and return the body. */
    public record Response(int status, JsonNode body) {
        public JsonNode expect(int expected) {
            if (status != expected) {
                throw new AssertionError("Expected HTTP " + expected + " but got " + status + ": " + body);
            }
            return body;
        }

        public JsonNode ok() {
            return expect(200);
        }

        public JsonNode created() {
            return expect(201);
        }

        /** Asserts an error response with this HTTP status and error code. */
        public JsonNode error(int expectedStatus, String code) {
            expect(expectedStatus);
            if (!code.equals(body.path("code").asText())) {
                throw new AssertionError("Expected error code " + code + " but got: " + body);
            }
            return body;
        }
    }
}
