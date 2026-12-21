package com.traveler.mes.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.LineFixture;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.PostgresKafkaIT;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** Per-product unit serial counters (decision #8) on real PostgreSQL row locks, and the V4_1 migration. */
class SerialCountersIT extends PostgresKafkaIT {

    @Test
    void concurrentReleasesOfOneProductGetDistinctUnbrokenSerials() throws Exception {
        LineFixture f = LineFixture.create(this);
        List<Long> drafts = new ArrayList<>();
        for (int i = 0; i < 8; i++) drafts.add(f.draftWorkOrder(3).get("id").asLong());

        ExecutorService pool = Executors.newFixedThreadPool(drafts.size());
        List<String> serials = new ArrayList<>();
        try {
            CyclicBarrier start = new CyclicBarrier(drafts.size());
            List<Future<Response>> futures = new ArrayList<>();
            for (long id : drafts) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return post(ENGINEER, "/api/v1/work-orders/" + id + "/release", null);
                }));
            }
            for (Future<Response> fu : futures) {
                for (JsonNode u : fu.get(60, TimeUnit.SECONDS).ok().get("units")) serials.add(u.get("serial").asText());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(serials).hasSize(24).doesNotHaveDuplicates();
        assertThat(serials.stream().sorted().toList())
                .isEqualTo(IntStream.rangeClosed(1, 24).mapToObj(n -> "SAT-%06d".formatted(n)).toList());
    }

    @Test
    void eachProductHasItsOwnCounter() {
        LineFixture f = LineFixture.create(this);
        f.releaseWorkOrder(2);
        long other = post(ADMIN, "/api/v1/products", Map.of("pn", "SAT-2", "name", "Other bus", "serial_prefix", "OTB"))
                .created().get("id").asLong();

        assertThat(jdbc.queryForObject("select next_value from serial_counters where name = ?", Long.class,
                "unit_serial_p" + f.productId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select next_value from serial_counters where name = ?", Long.class,
                "unit_serial_p" + other)).isEqualTo(1);
    }

    /**
     * A database migrated before V4 has a runtime sequence per released product. V4_1 must continue each
     * product where its sequence left off, drop the sequences, and take CREATE away from the app user.
     */
    @Test
    void v4_1ContinuesEachProductFromItsOldSequence() {
        String db = "migration_check";
        owner().execute("drop database if exists " + db + " with (force)");
        owner().execute("create database " + db);
        String url = "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/" + db;
        try {
            migrate(url, "3.1");
            JdbcTemplate old = owner(url);
            long released = insertProduct(old, "P-1", "PA");
            long untouched = insertProduct(old, "P-2", "PB");
            long neverUsed = insertProduct(old, "P-3", "PC");
            // as the old application did it: the app user created the sequence and drew 41 numbers
            old.execute("set role " + APP_USER + "; create sequence unit_serial_p" + released
                    + "; select setval('unit_serial_p" + released + "', 41); create sequence unit_serial_p"
                    + neverUsed + "; reset role");

            migrate(url, null);

            assertThat(counter(old, released)).isEqualTo(42);
            assertThat(counter(old, untouched)).isEqualTo(1);
            assertThat(counter(old, neverUsed)).isEqualTo(1);
            assertThat(old.queryForObject("select count(*) from pg_sequences where sequencename like 'unit_serial_p%'",
                    Long.class)).isZero();
            assertThat(old.queryForObject("select has_schema_privilege(?, 'public', 'CREATE')", Boolean.class,
                    APP_USER)).isFalse();
        } finally {
            owner().execute("drop database if exists " + db + " with (force)");
        }
    }

    private static void migrate(String url, String target) {
        var config = Flyway.configure()
                .dataSource(url, OWNER, OWNER)
                .locations("classpath:db/migration", "classpath:db/vendor/postgresql")
                .placeholders(Map.of("app_db_user", APP_USER, "app_db_password", APP_USER));
        if (target != null) config.target(target);
        config.load().migrate();
    }

    private static long insertProduct(JdbcTemplate db, String pn, String prefix) {
        return Nulls.require(db.queryForObject(
                "insert into products (pn, name, serial_prefix) values (?, ?, ?) returning id", Long.class, pn, pn, prefix),
                "product id");
    }

    private static long counter(JdbcTemplate db, long productId) {
        return Nulls.require(db.queryForObject("select next_value from serial_counters where name = ?", Long.class,
                "unit_serial_p" + productId), "counter of product " + productId);
    }
}
