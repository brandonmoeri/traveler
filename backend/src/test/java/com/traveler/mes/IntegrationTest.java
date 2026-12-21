package com.traveler.mes;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;

/**
 * Full-stack tests: real Spring context, MockMvc, H2 in PostgreSQL mode with the Flyway schema, and an
 * in-JVM Kafka broker for test-result ingest.
 * Each test starts from an empty database (reference data and users re-created).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1)
@Import(ApiTest.ClockConfig.class)
public abstract class IntegrationTest extends ApiTest {

    @Override
    protected void clearTables() {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        for (String table : jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'", String.class)) {
            if (!KEEP.contains(table)) jdbc.execute("TRUNCATE TABLE " + table + " RESTART IDENTITY");
        }
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
    }
}
