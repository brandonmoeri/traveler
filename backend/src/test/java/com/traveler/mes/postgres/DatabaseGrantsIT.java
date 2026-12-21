package com.traveler.mes.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.LineFixture;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.PostgresKafkaIT;
import org.junit.jupiter.api.Test;

/** What {@code db/vendor/postgresql} promises about the app's database user, checked on real PostgreSQL. */
class DatabaseGrantsIT extends PostgresKafkaIT {

    @Test
    void theAppConnectsAsTheRestrictedUser() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(APP_USER);
    }

    @Test
    void appUserCanAppendToTheAuditLogButNotRewriteIt() {
        LineFixture.create(this); // admin API calls, each audited
        long rows = Nulls.require(jdbc.queryForObject("select count(*) from audit_log", Long.class), "audit rows");
        assertThat(rows).isPositive();

        assertDenied("update audit_log set action = 'nothing_happened'");
        assertDenied("delete from audit_log");
        assertDenied("truncate audit_log");

        JsonNode report = get(ENGINEER, "/api/v1/audit/verify").ok();
        assertThat(report.get("valid").asBoolean()).isTrue();
        assertThat(report.get("checked").asLong()).isEqualTo(rows);
    }

    @Test
    void appUserCannotCreateObjectsOrTouchMigrationHistory() {
        assertDenied("create table scratch (id int)");
        assertDenied("create sequence scratch_seq");
        assertThat(jdbc.queryForObject("select has_schema_privilege(current_user, 'public', 'CREATE')",
                Boolean.class)).isFalse();

        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history", Long.class)).isPositive();
        assertDenied("insert into flyway_schema_history (installed_rank) values (9999)");
        assertDenied("delete from flyway_schema_history");
    }
}
