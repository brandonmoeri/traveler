package com.traveler.mes.hold;

import org.springframework.lang.Nullable;
import static com.traveler.mes.hold.HoldDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.defect.DefectRepository;
import com.traveler.mes.trace.TraceActionRepository;
import com.traveler.mes.execution.StepExecutionRepository;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.WorkOrderService;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Typed holds. A unit is ON_HOLD while any hold is active; releasing the last returns it to
 * COMPLETE (no current step), IN_PROCESS (work started) or QUEUED.
 * <ul>
 *   <li>DEFECT holds clear only through that defect's disposition ({@code DefectService}).</li>
 *   <li>TRACE holds clear only through their trace, unit by unit ({@code TraceService}).</li>
 *   <li>MANUAL holds clear through any engineer, with notes.</li>
 *   <li>An admin may override any hold, with a reason; recorded as {@code overridden}.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional
public class HoldService {
    private final HoldRepository holds;
    private final UnitService units;
    private final StepExecutionRepository executions;
    private final WorkOrderService workOrders;
    private final DefectRepository defects;
    private final TraceActionRepository traces;
    private final AuditService audit;
    private final Clock clock;

    public HoldView placeManual(String serial, PlaceHoldRequest req, User actor) {
        return HoldView.of(place(units.bySerial(serial), HoldSource.MANUAL, req.reason(), actor, null, null));
    }

    /** Entry point for every hold source. {@code actor} is null when the system places it (test failure). */
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold place(Unit unit, HoldSource source, String reason, User actor, Long defectId, Long traceActionId) {
        if (unit.getStatus() == UnitStatus.SCRAPPED || unit.getStatus() == UnitStatus.CANCELLED) {
            throw ApiException.conflict("UNIT_" + unit.getStatus(), unit.getSerial() + " is "
                    + unit.getStatus().name().toLowerCase() + "; it cannot be put on hold.");
        }
        Instant now = Instant.now(clock);
        Hold h = new Hold();
        h.setUnit(unit);
        h.setSource(source);
        h.setReason(reason);
        h.setDefectId(defectId);
        h.setTraceActionId(traceActionId);
        h.setPlacedBy(actor);
        h.setPlacedAt(now);
        holds.save(h);

        UnitStatus before = unit.getStatus();
        unit.setStatus(UnitStatus.ON_HOLD);
        units.touch(unit, now);

        Map<String, Object> data = new HashMap<>();
        data.put("unit", unit.getSerial());
        data.put("source", source);
        data.put("reason", reason);
        if (defectId != null) data.put("defect_id", defectId);
        if (traceActionId != null) data.put("trace_action_id", traceActionId);
        audit.record(actor, "hold", h.getId(), "placed", data);
        if (before != UnitStatus.ON_HOLD) {
            audit.record(actor, "unit", unit.getId(), "status_changed",
                    Map.of("from", before, "to", UnitStatus.ON_HOLD, "hold_id", h.getId()));
        }
        return h;
    }

    /** The engineer-facing release: MANUAL holds only. */
    public HoldView releaseManual(Long holdId, ReleaseHoldRequest req, User actor) {
        Hold h = hold(holdId);
        switch (h.getSource()) {
            case DEFECT -> throw ApiException.conflict("HOLD_TYPE_MISMATCH", "This is a defect hold. It clears when "
                    + defectLabel(h.getDefectId())
                    + " is dispositioned.");
            case TRACE -> throw ApiException.conflict("HOLD_TYPE_MISMATCH", "This is a trace hold. It clears when the unit"
                    + " is marked cleared or affected in "
                    + traceLabel(h.getTraceActionId()) + ".");
            case MANUAL -> release(h, req.notes(), actor);
        }
        return HoldView.of(h);
    }

    /** Admin override of any hold type. The reason is mandatory and recorded. */
    public HoldView override(Long holdId, OverrideHoldRequest req, User admin) {
        Hold h = hold(holdId);
        releaseInternal(h, "ADMIN OVERRIDE: " + req.reason(), admin, "overridden");
        return HoldView.of(h);
    }

    /** Releases a hold of any type: for the owning workflow (disposition, trace) only. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Hold h, String notes, User actor) {
        releaseInternal(h, notes, actor, "released");
    }

    /** Releases every active hold of a unit (used when it is scrapped). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAll(Unit unit, String notes, User actor) {
        for (Hold h : holds.findByUnitIdAndReleasedAtIsNullOrderByIdAsc(unit.getId())) {
            releaseInternal(h, notes, actor, "released");
        }
    }

    private void releaseInternal(Hold h, String notes, User actor, String action) {
        if (!h.isActive()) {
            throw ApiException.conflict("HOLD_ALREADY_RELEASED", "Hold " + h.getId() + " was already released.");
        }
        Instant now = Instant.now(clock);
        h.setReleasedBy(actor);
        h.setReleasedAt(now);
        h.setReleaseNotes(notes);
        holds.flush();

        Unit unit = h.getUnit();
        units.touch(unit, now);
        audit.record(actor, "hold", h.getId(), action,
                Map.of("unit", unit.getSerial(), "source", h.getSource(), "notes", notes));

        if (unit.getStatus() == UnitStatus.ON_HOLD && holds.countByUnitIdAndReleasedAtIsNull(unit.getId()) == 0) {
            UnitStatus restored = unit.getCurrentStep() == null ? UnitStatus.COMPLETE
                    : executions.existsByUnitId(unit.getId()) ? UnitStatus.IN_PROCESS
                    : UnitStatus.QUEUED;
            unit.setStatus(restored);
            audit.record(actor, "unit", unit.getId(), "status_changed",
                    Map.of("from", UnitStatus.ON_HOLD, "to", restored, "hold_id", h.getId()));
            if (restored == UnitStatus.COMPLETE) {
                if (unit.getCompletedAt() == null) unit.setCompletedAt(now);
                workOrders.onUnitProgress(unit.getWorkOrder(), actor);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<HoldView> active() {
        return holds.findAllActive().stream().map(HoldView::of).toList();
    }

    @Transactional(readOnly = true)
    public List<HoldView> forUnit(String serial) {
        return holds.findByUnitIdOrderByIdAsc(units.bySerial(serial).getId()).stream().map(HoldView::of).toList();
    }

    private String defectLabel(@Nullable Long defectId) {
        if (defectId == null) return "its defect";
        return defects.findById(defectId).map(d -> d.getDefectNumber()).orElse("its defect");
    }

    private String traceLabel(@Nullable Long traceId) {
        if (traceId == null) return "its trace";
        return traces.findById(traceId).map(t -> t.getTraceNumber()).orElse("its trace");
    }

    private Hold hold(Long id) {
        return Nulls.find(holds, id, () -> ApiException.notFound("HOLD_NOT_FOUND", "Hold " + id + " not found."));
    }
}
