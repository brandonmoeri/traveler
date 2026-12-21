package com.traveler.mes.workorder;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Business numbers, all from {@code serial_counters} rows locked FOR UPDATE, so concurrent callers queue
 * up instead of reusing a number, and a rolled-back transaction gives its numbers back.
 *
 * <p>Unit serials: {@code {prefix}-{6+ digits}} (e.g. {@code SAT-000142}) from one counter per product,
 * {@code unit_serial_p{productId}}, which never resets. Two releases of the same product take turns on that
 * row; releases of different products don't wait for each other. Build date lives in the database and on
 * the label, not in the serial.
 *
 * <p>Other numbers (WO-, D-, T-) come from their own named counters.
 */
@Service
@RequiredArgsConstructor
public class SerialNumberService {
    static final String WORK_ORDER = "work_order";

    private final SerialCounterRepository counters;

    public static String counterName(long productId) {
        return "unit_serial_p" + productId;
    }

    /** Called in the transaction that creates a product. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createProductCounter(long productId) {
        SerialCounter c = new SerialCounter();
        c.setName(counterName(productId));
        c.setNextValue(1);
        counters.save(c);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String nextWorkOrderNumber() {
        return nextNumber(WORK_ORDER, "WO-%05d");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String[] nextUnitSerials(long productId, String prefix, int count) {
        SerialCounter c = lock(counterName(productId));
        long first = c.getNextValue();
        c.setNextValue(first + count);
        String[] serials = new String[count];
        for (int i = 0; i < count; i++) {
            serials[i] = format(prefix, first + i);
        }
        return serials;
    }

    /** Next number from a named counter, e.g. {@code nextNumber("defect", "D-%05d")}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String nextNumber(String counter, String format) {
        SerialCounter c = lock(counter);
        long value = c.getNextValue();
        c.setNextValue(value + 1);
        return format.formatted(value);
    }

    private SerialCounter lock(String counter) {
        return counters.lockByName(counter)
                .orElseThrow(() -> new IllegalStateException("Missing serial counter " + counter));
    }

    static String format(String prefix, long seq) {
        return "%s-%06d".formatted(prefix, seq);
    }
}
