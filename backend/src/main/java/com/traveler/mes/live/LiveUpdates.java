package com.traveler.mes.live;

import com.traveler.mes.defect.Defect;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.workorder.WorkOrder;
import java.util.*;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Collects "this changed" notices during a transaction and sends them only after it commits, one per
 * entity per transaction. The message content is taken just before commit, so it shows the final state.
 * A rolled-back transaction sends nothing.
 */
@Component
@RequiredArgsConstructor
public class LiveUpdates {
    private final LiveSocketHandler socket;

    public void unitChanged(Unit u) {
        queue("unit:" + u.getId(), () -> {
            RoutingStep s = u.getCurrentStep();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "unit");
            m.put("serial", u.getSerial());
            m.put("status", u.getStatus().name());
            m.put("station_code", s == null ? null : s.getStation().getCode());
            m.put("step_seq", s == null ? null : s.getSeq());
            m.put("work_order_id", u.getWorkOrder().getId());
            return m;
        });
    }

    public void defectChanged(Defect d) {
        queue("defect:" + d.getId(), () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "defect");
            m.put("defect_number", d.getDefectNumber());
            m.put("status", d.getStatus().name());
            m.put("serial", d.getUnit().getSerial());
            return m;
        });
    }

    public void workOrderChanged(WorkOrder wo) {
        queue("work_order:" + wo.getId(), () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "work_order");
            m.put("wo_number", wo.getWoNumber());
            m.put("status", wo.getStatus().name());
            return m;
        });
    }

    private void queue(String key, Supplier<Map<String, Object>> snapshot) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            socket.broadcast(snapshot.get());
            return;
        }
        Batch batch = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Batch.class::isInstance).map(Batch.class::cast).findFirst()
                .orElseGet(() -> {
                    Batch b = new Batch();
                    TransactionSynchronizationManager.registerSynchronization(b);
                    return b;
                });
        batch.pending.putIfAbsent(key, snapshot);
    }

    /** Lives for one transaction (synchronizations of a suspended outer transaction are not visible here). */
    private final class Batch implements TransactionSynchronization {
        final Map<String, Supplier<Map<String, Object>>> pending = new LinkedHashMap<>();
        List<Map<String, Object>> messages = List.of();

        @Override
        public void beforeCommit(boolean readOnly) {
            messages = pending.values().stream().map(s -> s.get()).toList();
        }

        @Override
        public void afterCommit() {
            messages.forEach(socket::broadcast);
        }
    }
}
