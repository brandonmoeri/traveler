package com.traveler.mes.workorder;

import com.traveler.mes.common.Nulls;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unit serials: {@code {prefix}-{6+ digits}} (e.g. {@code SAT-000142}) from one database sequence per product,
 * {@code unit_serial_p{productId}}. Sequences never reset, never hand out a number twice and never block,
 * so concurrent releases cannot collide (their serials may interleave). Build date lives in the database and
 * on the label, not in the serial.
 *
 * <p>Other business numbers (WO-, D-, T-) come from {@code serial_counters} rows locked FOR UPDATE.
 */
@Service
@RequiredArgsConstructor
public class SerialNumberService {
    static final String WORK_ORDER = "work_order";

    private final SerialCounterRepository counters;
    private final JdbcTemplate jdbc;

    public static String sequenceName(long productId) {
        return "unit_serial_p" + productId;
    }

    /** Called when a product is created. Idempotent. */
    public void createProductSequence(long productId) {
        jdbc.execute("create sequence if not exists " + sequenceName(productId) + " start with 1");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String nextWorkOrderNumber() {
        return nextNumber(WORK_ORDER, "WO-%05d");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String[] nextUnitSerials(long productId, String prefix, int count) {
        createProductSequence(productId); // products created before V3 get their sequence on first use
        String sql = "select nextval('" + sequenceName(productId) + "')";
        String[] serials = new String[count];
        for (int i = 0; i < count; i++) {
            Long next = jdbc.queryForObject(sql, Long.class);
            serials[i] = format(prefix, Nulls.require(next, "nextval of " + sequenceName(productId)));
        }
        return serials;
    }

    /** Next number from a named counter, e.g. {@code nextNumber("defect", "D-%05d")}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String nextNumber(String counter, String format) {
        SerialCounter c = counters.lockByName(counter)
                .orElseThrow(() -> new IllegalStateException("Missing serial counter " + counter));
        long value = c.getNextValue();
        c.setNextValue(value + 1);
        return format.formatted(value);
    }

    static String format(String prefix, long seq) {
        return "%s-%06d".formatted(prefix, seq);
    }
}
