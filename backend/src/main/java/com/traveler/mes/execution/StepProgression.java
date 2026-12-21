package com.traveler.mes.execution;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.WorkOrderService;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves a unit past a finished step: to the next routing step, or to COMPLETE after the last one.
 * Shared by manual completion, passing test results and use-as-is dispositions.
 */
@Service
@RequiredArgsConstructor
public class StepProgression {
    private final UnitService units;
    private final WorkOrderService workOrders;
    private final AuditService audit;

    /** @return the next step, or empty when the unit has finished its routing. {@code actor} may be null (system). */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RoutingStep> advance(Unit unit, RoutingStep from, User actor, Instant now) {
        units.touch(unit, now);
        Optional<RoutingStep> next = unit.getRouting().stepAfter(from);
        if (next.isPresent()) {
            RoutingStep n = next.get();
            unit.setCurrentStep(n);
            unit.setStepEnteredAt(now);
            audit.record(actor, "unit", unit.getId(), "moved",
                    Map.of("from_step", from.getSeq(), "to_step", n.getSeq(), "to_station", n.getStation().getCode()));
            return next;
        }
        unit.setCurrentStep(null);
        unit.setStepEnteredAt(null);
        audit.record(actor, "unit", unit.getId(), "routing_finished", Map.of("last_step", from.getSeq()));
        if (unit.getStatus() != UnitStatus.ON_HOLD) { // a held unit becomes COMPLETE when its last hold clears
            UnitStatus before = unit.getStatus();
            unit.setStatus(UnitStatus.COMPLETE);
            unit.setCompletedAt(now);
            audit.record(actor, "unit", unit.getId(), "status_changed", Map.of("from", before, "to", UnitStatus.COMPLETE));
            workOrders.onUnitProgress(unit.getWorkOrder(), actor);
        }
        return Optional.empty();
    }
}
