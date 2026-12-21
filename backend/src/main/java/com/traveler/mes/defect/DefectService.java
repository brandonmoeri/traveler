package com.traveler.mes.defect;

import static com.traveler.mes.defect.DefectDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.execution.*;
import com.traveler.mes.hold.Hold;
import com.traveler.mes.hold.HoldDtos.HoldView;
import com.traveler.mes.hold.HoldRepository;
import com.traveler.mes.hold.HoldService;
import com.traveler.mes.live.LiveUpdates;
import com.traveler.mes.hold.HoldSource;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.SerialNumberService;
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
 * Workflow 3: defects and dispositions.
 *
 * <ul>
 *   <li><b>Rework</b> to step N (at or before where the defect was found): later work is superseded and the
 *       unit goes back to step N. Every active part installed at or after step N is queued for review; the
 *       unit cannot be scanned until each is kept or removed. Limited per routing ({@code max_rework_loops}).</li>
 *   <li><b>Use as-is</b>: releases the defect hold. A failed test step counts as passed and the unit moves on;
 *       an out-of-limit reading is waived so its step can complete.</li>
 *   <li><b>Scrap</b>: the unit ends. All its holds are released and its other open defects closed.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional
public class DefectService {
    private final DefectRepository defects;
    private final DispositionRepository dispositions;
    private final ReworkReviewRepository reviews;
    private final HoldRepository holdRepo;
    private final HoldService holds;
    private final StepExecutionRepository executions;
    private final PartInstallRepository installs;
    private final MeasurementRepository measurements;
    private final UnitService units;
    private final StepProgression progression;
    private final WorkOrderService workOrders;
    private final SerialNumberService numbers;
    private final AuditService audit;
    private final LiveUpdates live;
    private final Clock clock;

    // ------------------------------------------------------------------ open
    /**
     * Opens a defect and puts the unit on a DEFECT hold, in the caller's transaction.
     * {@code actor} is null when the system opens it (test station).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Defect open(Unit unit, DefectSource source, String category, String description,
                       StepExecution execution, Long testResultId, Long measurementId, User actor) {
        if (unit.getStatus() == UnitStatus.SCRAPPED) {
            throw ApiException.conflict("UNIT_SCRAPPED", unit.getSerial() + " is scrapped.");
        }
        Defect d = new Defect();
        d.setDefectNumber(numbers.nextNumber("defect", "D-%05d"));
        d.setUnit(unit);
        d.setSource(source);
        d.setCategory(category);
        d.setDescription(description);
        d.setRoutingStep(execution != null ? execution.getRoutingStep() : unit.getCurrentStep());
        d.setExecution(execution);
        d.setTestResultId(testResultId);
        d.setMeasurementId(measurementId);
        d.setStatus(DefectStatus.OPEN);
        d.setOpenedBy(actor);
        d.setOpenedAt(Instant.now(clock));
        defects.save(d);
        live.defectChanged(d);

        Map<String, Object> data = new HashMap<>();
        data.put("unit", unit.getSerial());
        data.put("source", source);
        data.put("description", description);
        if (testResultId != null) data.put("test_result_id", testResultId);
        if (measurementId != null) data.put("measurement_id", measurementId);
        audit.record(actor, "defect", d.getId(), "opened", data);

        holds.place(unit, HoldSource.DEFECT, "Defect " + d.getDefectNumber() + ": " + description,
                actor, d.getId(), null);
        return d;
    }

    /** Technician (or engineer) flags a defect on a unit. */
    public DefectView flag(String serial, FlagDefectRequest req, User actor) {
        Unit unit = units.bySerial(serial);
        StepExecution open = unit.getCurrentStep() == null ? null : executions
                .findFirstByUnitIdAndRoutingStepIdAndStatus(unit.getId(), unit.getCurrentStep().getId(), ExecutionStatus.OPEN)
                .orElse(null);
        return view(open(unit, DefectSource.TECHNICIAN, req.category(), req.description(), open, null, null, actor));
    }

    // ------------------------------------------------------------------ read
    @Transactional(readOnly = true)
    public List<DefectView> list(DefectStatus status) {
        List<Defect> found = status == null ? defects.findAllByOrderByIdDesc()
                : defects.findByStatusOrderByOpenedAtAscIdAsc(status);
        return found.stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public DefectDetail get(Long id) {
        Defect d = defect(id);
        Unit unit = d.getUnit();
        int reworks = (int) dispositions.countByDefectUnitIdAndDecision(unit.getId(), DispositionDecision.REWORK);
        int limit = unit.getRouting().getMaxReworkLoops();
        List<StepOption> targets = unit.getRouting().getSteps().stream()
                .filter(s -> s.getSeq() <= reworkCeiling(d))
                .map(s -> new StepOption(s.getId(), s.getSeq(), s.getName(), s.getStation().getCode())).toList();
        List<HoldView> active = holdRepo.findByUnitIdAndReleasedAtIsNullOrderByIdAsc(unit.getId()).stream()
                .map(HoldView::of).toList();
        return new DefectDetail(view(d), reworks, limit, reworks < limit, targets, active);
    }

    // ------------------------------------------------------------------ disposition
    public DefectView disposition(Long id, DispositionRequest req, User actor) {
        Defect d = defect(id);
        if (d.getStatus() != DefectStatus.OPEN) {
            throw ApiException.conflict("DEFECT_NOT_OPEN",
                    "Defect " + d.getDefectNumber() + " is already " + d.getStatus().name().toLowerCase() + ".");
        }
        Unit unit = d.getUnit();
        Instant now = Instant.now(clock);

        Disposition disp = new Disposition();
        disp.setDefect(d);
        disp.setDecision(req.decision());
        disp.setNotes(req.notes());
        disp.setDecidedBy(actor);
        disp.setDecidedAt(now);

        switch (req.decision()) {
            case REWORK -> rework(d, disp, req.reworkToStepId(), actor, now);
            case USE_AS_IS -> useAsIs(d, actor, now);
            case SCRAP -> scrap(d, actor, now);
        }
        dispositions.save(disp);
        d.setStatus(DefectStatus.DISPOSITIONED);
        live.defectChanged(d);

        Map<String, Object> data = new HashMap<>();
        data.put("unit", unit.getSerial());
        data.put("decision", req.decision());
        data.put("notes", req.notes());
        if (disp.getReworkToStep() != null) data.put("rework_to_step", disp.getReworkToStep().getSeq());
        audit.record(actor, "defect", d.getId(), "dispositioned", data);
        return view(d);
    }

    private void rework(Defect d, Disposition disp, Long targetId, User actor, Instant now) {
        Unit unit = d.getUnit();
        if (targetId == null) {
            throw ApiException.invalid("REWORK_STEP_REQUIRED", "Choose the step the unit goes back to.");
        }
        int limit = unit.getRouting().getMaxReworkLoops();
        long done = dispositions.countByDefectUnitIdAndDecision(unit.getId(), DispositionDecision.REWORK);
        if (done >= limit) {
            throw ApiException.conflict("REWORK_LIMIT_REACHED", unit.getSerial() + " has been reworked " + done
                    + " time(s); the routing allows " + limit + ". Choose use as-is or scrap.");
        }
        RoutingStep target = unit.getRouting().getSteps().stream()
                .filter(s -> s.getId().equals(targetId)).findFirst()
                .orElseThrow(() -> ApiException.invalid("INVALID_REWORK_STEP", "That step is not on this unit's routing."));
        if (target.getSeq() > reworkCeiling(d)) {
            throw ApiException.invalid("INVALID_REWORK_STEP",
                    "Rework must go back to the step where the defect was found or earlier.");
        }
        disp.setReworkToStep(target);

        // Undo later work: open and completed attempts at or after the target are superseded.
        for (StepExecution ex : executions.findByUnitIdOrderByIdAsc(unit.getId())) {
            if (ex.getRoutingStep().getSeq() >= target.getSeq()
                    && (ex.getStatus() == ExecutionStatus.OPEN || ex.getStatus() == ExecutionStatus.COMPLETE)) {
                ex.setStatus(ExecutionStatus.SUPERSEDED);
                audit.record(actor, "execution", ex.getId(), "superseded", Map.of("defect", d.getDefectNumber()));
            }
        }
        // Every active part installed at or after the target must be kept or removed before rework starts.
        int queued = 0;
        for (PartInstall p : installs.findByUnitIdOrderByIdAsc(unit.getId())) {
            if (p.isActive() && p.getExecution().getRoutingStep().getSeq() >= target.getSeq()) {
                ReworkReview r = new ReworkReview();
                r.setDefect(d);
                r.setUnit(unit);
                r.setPartInstall(p);
                reviews.save(r);
                queued++;
            }
        }
        unit.setCurrentStep(target);
        unit.setStepEnteredAt(now);
        units.touch(unit, now);
        audit.record(actor, "unit", unit.getId(), "reworked", Map.of(
                "defect", d.getDefectNumber(), "to_step", target.getSeq(), "parts_to_review", queued));

        releaseDefectHold(d, "Rework to step " + target.getSeq(), actor);
        workOrders.onUnitProgress(unit.getWorkOrder(), actor); // a CLOSED work order stays closed
    }

    private void useAsIs(Defect d, User actor, Instant now) {
        Unit unit = d.getUnit();
        Long measurementId = d.getMeasurementId();
        if (measurementId != null) {
            measurements.findById(measurementId).ifPresent(m -> m.setWaivedByDefectId(d.getId()));
        }
        releaseDefectHold(d, "Use as-is", actor);
        if (d.getSource() == DefectSource.TEST_FAIL && d.getRoutingStep() != null
                && unit.getCurrentStep() != null && unit.getCurrentStep().getId().equals(d.getRoutingStep().getId())) {
            progression.advance(unit, d.getRoutingStep(), actor, now); // the failed test is accepted
        }
    }

    private void scrap(Defect d, User actor, Instant now) {
        Unit unit = d.getUnit();
        UnitStatus before = unit.getStatus();
        unit.setStatus(UnitStatus.SCRAPPED);
        unit.setCurrentStep(null);
        unit.setStepEnteredAt(null);
        units.touch(unit, now);
        for (StepExecution ex : executions.findByUnitIdOrderByIdAsc(unit.getId())) {
            if (ex.getStatus() == ExecutionStatus.OPEN) ex.setStatus(ExecutionStatus.SUPERSEDED);
        }
        holds.releaseAll(unit, "Unit scrapped (" + d.getDefectNumber() + ")", actor);
        for (Defect other : defects.findByUnitIdAndStatus(unit.getId(), DefectStatus.OPEN)) {
            if (other.getId().equals(d.getId())) continue;
            other.setStatus(DefectStatus.CLOSED);
            live.defectChanged(other);
            other.setClosedAt(now);
            other.setClosedNote("Unit scrapped through " + d.getDefectNumber());
            audit.record(actor, "defect", other.getId(), "closed", Map.of("scrapped_by", d.getDefectNumber()));
        }
        audit.record(actor, "unit", unit.getId(), "status_changed",
                Map.of("from", before, "to", UnitStatus.SCRAPPED, "defect", d.getDefectNumber()));
        workOrders.onUnitProgress(unit.getWorkOrder(), actor);
    }

    /** The defect's own hold; may already have been released by an admin override. */
    private void releaseDefectHold(Defect d, String notes, User actor) {
        for (Hold h : holdRepo.findByUnitIdAndReleasedAtIsNullOrderByIdAsc(d.getUnit().getId())) {
            if (h.getSource() == HoldSource.DEFECT && d.getId().equals(h.getDefectId())) {
                holds.release(h, d.getDefectNumber() + " dispositioned: " + notes, actor);
            }
        }
    }

    /** Highest step seq a rework may target: where the defect was found, else the unit's current step, else the last. */
    private int reworkCeiling(Defect d) {
        if (d.getRoutingStep() != null) return d.getRoutingStep().getSeq();
        Unit u = d.getUnit();
        if (u.getCurrentStep() != null) return u.getCurrentStep().getSeq();
        return u.getRouting().getSteps().size();
    }

    // ------------------------------------------------------------------ rework part review
    @Transactional(readOnly = true)
    public List<ReworkReviewView> reviews(String serial) {
        return reviews.findByUnitIdOrderByIdAsc(units.bySerial(serial).getId()).stream().map(DefectService::view).toList();
    }

    public ReworkReviewView decideReview(Long reviewId, ReworkReviewRequest req, User actor) {
        ReworkReview r = Nulls.find(reviews, reviewId, () -> ApiException.notFound("REWORK_REVIEW_NOT_FOUND", "Review item " + reviewId + " not found."));
        if (r.getDecision() != null) {
            throw ApiException.conflict("REWORK_REVIEW_DECIDED", "This part was already reviewed.");
        }
        Unit unit = r.getUnit();
        if (unit.getStatus() == UnitStatus.ON_HOLD || unit.getStatus() == UnitStatus.SCRAPPED) {
            throw ApiException.conflict("UNIT_" + unit.getStatus(), unit.getSerial() + " is "
                    + unit.getStatus().name().toLowerCase().replace('_', ' ') + "; parts cannot be reviewed now.");
        }
        String reason = req.reason() == null || req.reason().isBlank() ? null : req.reason().trim();
        Instant now = Instant.now(clock);
        PartInstall p = r.getPartInstall();
        if (req.decision() == ReworkDecision.REMOVE) {
            if (reason == null) {
                throw ApiException.invalid("REASON_REQUIRED", "Say why part " + p.getPartNumber().getPn() + " was removed.");
            }
            if (p.isActive()) {
                p.setRemovedAt(now);
                p.setRemovedBy(actor);
                p.setRemovedReason(reason);
                audit.record(actor, "part_install", p.getId(), "removed", Map.of("unit", unit.getSerial(),
                        "pn", p.getPartNumber().getPn(), "lot", p.getLotNumber(), "reason", reason, "rework_review", r.getId()));
            }
        }
        r.setDecision(req.decision());
        r.setReason(reason);
        r.setDecidedBy(actor);
        r.setDecidedAt(now);
        units.touch(unit, now);
        audit.record(actor, "rework_review", r.getId(), "decided", Map.of("unit", unit.getSerial(),
                "decision", req.decision(), "part_install_id", p.getId()));
        return view(r);
    }

    // ------------------------------------------------------------------ views
    private Defect defect(Long id) {
        return Nulls.find(defects, id, () -> ApiException.notFound("DEFECT_NOT_FOUND", "Defect " + id + " not found."));
    }

    DefectView view(Defect d) {
        RoutingStep s = d.getRoutingStep();
        DispositionView dv = dispositions.findByDefectId(d.getId()).map(x -> new DispositionView(x.getDecision(),
                x.getReworkToStep() == null ? null : x.getReworkToStep().getSeq(),
                x.getReworkToStep() == null ? null : x.getReworkToStep().getName(),
                x.getNotes(), x.getDecidedBy().getUsername(), x.getDecidedAt())).orElse(null);
        return new DefectView(d.getId(), d.getDefectNumber(), d.getUnit().getSerial(), d.getUnit().getStatus().name(),
                d.getSource(), d.getCategory(), d.getDescription(),
                s == null ? null : s.getSeq(), s == null ? null : s.getName(),
                s == null ? null : s.getStation().getCode(), d.getTestResultId(), d.getMeasurementId(), d.getStatus(),
                d.getOpenedBy() == null ? "system" : d.getOpenedBy().getUsername(), d.getOpenedAt(),
                d.getClosedAt(), d.getClosedNote(), dv);
    }

    static ReworkReviewView view(ReworkReview r) {
        PartInstall p = r.getPartInstall();
        return new ReworkReviewView(r.getId(), r.getDefect().getDefectNumber(), p.getId(), p.getPartNumber().getPn(),
                p.getLotNumber(), p.getPartSerial(), p.getQty(), p.getExecution().getRoutingStep().getSeq(),
                r.getDecision(), r.getReason(), r.getDecidedBy() == null ? null : r.getDecidedBy().getUsername(),
                r.getDecidedAt());
    }
}
