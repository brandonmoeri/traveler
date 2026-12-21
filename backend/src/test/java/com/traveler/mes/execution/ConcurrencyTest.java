package com.traveler.mes.execution;

import static org.assertj.core.api.Assertions.assertThat;
import com.traveler.mes.common.Nulls;

import com.fasterxml.jackson.databind.JsonNode;
import com.traveler.mes.IntegrationTest;
import com.traveler.mes.LineFixture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

/** Two tablets acting on the same unit at the same moment: exactly one wins, the rest get a clear 409. */
class ConcurrencyTest extends IntegrationTest {

    @Test
    void concurrentScansOpenExactlyOneExecution() throws Exception {
        LineFixture f = LineFixture.create(this);
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));

        List<Response> results = race(8, () -> post(TECH, "/api/v1/stations/" + f.kitting + "/scan",
                Map.of("serial", serial)));

        assertThat(jdbc.queryForObject("select count(*) from step_executions", Integer.class)).isEqualTo(1);
        long executionId = Nulls.require(jdbc.queryForObject("select id from step_executions", Long.class), "execution id");
        for (Response r : results) {
            if (r.status() == 200) {
                assertThat(r.body().get("execution_id").asLong()).isEqualTo(executionId);
            } else {
                r.error(409, "CONCURRENT_MODIFICATION");
            }
        }
    }

    @Test
    void concurrentCompletesAdvanceTheUnitOnce() throws Exception {
        LineFixture f = LineFixture.create(this);
        String serial = LineFixture.firstSerial(f.releaseWorkOrder(1));
        JsonNode ex = f.scan(TECH, f.kitting, serial);
        f.checkAll(TECH, ex);
        long id = ex.get("execution_id").asLong();

        List<Response> results = race(8, () -> f.complete(TECH, id));

        assertThat(results).filteredOn(r -> r.status() == 200).hasSize(1);
        assertThat(results).filteredOn(r -> r.status() != 200).allSatisfy(r ->
                assertThat(r.body().get("code").asText()).isIn("CONCURRENT_MODIFICATION", "EXECUTION_NOT_OPEN"));
        JsonNode unit = get(ENGINEER, "/api/v1/units/" + serial).ok().get("unit");
        assertThat(unit.get("step_seq").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select count(*) from audit_log where entity_type = 'unit' and action = 'moved'", Integer.class))
                .isEqualTo(1);
    }

    private static List<Response> race(int n, Callable<Response> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CyclicBarrier start = new CyclicBarrier(n);
            List<Future<Response>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            List<Response> out = new ArrayList<>();
            for (Future<Response> fu : futures) out.add(fu.get(30, TimeUnit.SECONDS));
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
