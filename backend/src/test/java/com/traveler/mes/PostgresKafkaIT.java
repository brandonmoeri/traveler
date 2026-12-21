package com.traveler.mes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.SQLException;
import java.util.List;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Full-stack tests against real PostgreSQL 16 and Kafka in Docker, configured like production: Flyway
 * migrates as the schema owner ({@code traveler}) and the application connects as {@code traveler_app},
 * so the grants in {@code db/vendor/postgresql} are what's being tested. No H2, no embedded broker.
 *
 * <p>The containers start once per JVM and are shared by every subclass (one Spring context). Without
 * Docker, every subclass is skipped; CI runs them.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ApiTest.ClockConfig.class)
@Testcontainers(disabledWithoutDocker = true)
public abstract class PostgresKafkaIT extends ApiTest {
    public static final String OWNER = "traveler";
    public static final String APP_USER = "traveler_app";

    protected static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16")
            .withDatabaseName("traveler").withUsername(OWNER).withPassword(OWNER);
    // Kafka 3.9 also advertises the controller listener and refuses 0.0.0.0 there; Testcontainers binds it to
    // 0.0.0.0, so give the controller localhost (the quorum voter is already 1@localhost:9094).
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.0")
            .withEnv("KAFKA_LISTENERS", "PLAINTEXT://0.0.0.0:9092,BROKER://0.0.0.0:9093,CONTROLLER://localhost:9094");

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            KAFKA.start();
        }
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", () -> APP_USER);
        r.add("spring.datasource.password", () -> APP_USER);
        r.add("spring.flyway.user", () -> OWNER);
        r.add("spring.flyway.password", () -> OWNER);
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("traveler.dashboard.push-enabled", () -> "false");
    }

    /** Connects as the schema owner: test setup and cleanup the app user isn't allowed to do. */
    protected static JdbcTemplate owner() {
        return owner(PG.getJdbcUrl());
    }

    protected static JdbcTemplate owner(String url) {
        return new JdbcTemplate(new DriverManagerDataSource(url, OWNER, OWNER));
    }

    @Override
    protected void clearTables() {
        List<String> tables = owner().queryForList(
                "select tablename from pg_tables where schemaname = 'public'", String.class).stream()
                .filter(t -> !KEEP.contains(t)).toList();
        owner().execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
    }

    /** Runs {@code sql} as the app user and asserts PostgreSQL refused it: 42501 insufficient_privilege. */
    protected void assertDenied(String sql) {
        DataAccessException e = catchThrowableOfType(DataAccessException.class, () -> jdbc.execute(sql));
        assertThat(e).as("expected permission denied for: %s", sql).isNotNull();
        assertThat(e.getMostSpecificCause()).isInstanceOf(SQLException.class);
        assertThat(((SQLException) e.getMostSpecificCause()).getSQLState()).as(sql).isEqualTo("42501");
    }
}
