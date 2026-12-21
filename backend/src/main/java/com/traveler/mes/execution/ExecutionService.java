package com.traveler.mes.execution;

import static com.traveler.mes.execution.ExecutionDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.defect.Defect;
import com.traveler.mes.defect.DefectService;
import com.traveler.mes.defect.DefectSource;
import com.traveler.mes.defect.ReworkReviewRepository;
import com.traveler.mes.hold.HoldRepository;
import com.traveler.mes.lot.Lot;
import com.traveler.mes.lot.LotRepository;
import com.traveler.mes.lot.LotStatus;
import com.traveler.mes.reference.*;
import com.traveler.mes.routing.*;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.WorkOrderService;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Technician workflow at a station: scan a unit, tick the checklist, scan parts, record
 * measurements, complete the step. Every mutation is audited in the same transaction.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ExecutionService {
    private final StepExecutionRepository executions;
    private final ChecklistResultRepository checklistResults;
    private final PartInstallRepository installs;
    private final MeasurementRepository measurements;
    private final PartNumberRepository partNumbers;
    private final HoldRepository holds;
    private final ReferenceDataService reference;
    private final UnitService units;
    private final WorkOrderService workOrders;
    private final StepProgression progression;
    private final DefectService defects;
    private final ReworkReviewRepository reworkReviews;
    private final LabelParser labels;
    private final LotRepository lots;
    private final AuditService audit;
    private final Clock clock;

    // ------------------------------------------------------------------ scan
    /** Opens (or resumes) the execution of the unit's current step at this station. */
    public ExecutionView scan(Long stationId, String serial, User actor) {
        Station station = reference.station(stationId);
        Unit unit = units.bySerial(serial.trim());
        requireWorkable(unit);
        List<String> pendingReview = reworkReviews.findByUnitIdAndDecisionIsNullOrderByIdAsc(unit.getId()).stream()
                .map(r -> r.getPartInstall().getPartNumber().getPn() + " lot " + r.getPartInstall().getLotNumber()
                        + (r.getPartInstall().getPartSerial() == null ? "" : " SN " + r.getPartInstall().getPartSerial()))
                .toList();
        if (!pendingReview.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "REWORK_REVIEW_PENDING", unit.getSerial() + " is being reworked. "
                    + "Keep or remove each part listed before starting work.", pendingReview);
        }
        RoutingStep step = unit.getCurrentStep();
        if (!step.getStation().getId().equals(station.getId())) {
            throw ApiException.conflict("WRONG_STATION",
                    "This unit belongs at " + step.getStation().label() + " (step " + step.getSeq() + ": " + step.getName() + ").");
        }

        Optional<StepExecution> open = executions.findFirstByUnitIdAndRoutingStepIdAndStatus(
                unit.getId(), step.getId(), ExecutionStatus.OPEN);
        if (open.isPresent()) {
            return view(open.get());
        }

        Instant now = Instant.now(clock);
        StepExecution ex = new StepExecution();
        ex.setUnit(unit);
        ex.setRoutingStep(step);
        ex.setStation(station);
        ex.setOperator(actor);
        ex.setAttempt((int) executions.countByUnitIdAndRoutingStepId(unit.getId(), step.getId()) + 1);
        ex.setStatus(ExecutionStatus.OPEN);
        ex.setStartedAt(now);
        executions.save(ex);

        units.touch(unit, now);
        audit.record(actor, "execution", ex.getId(), "started", Map.of(
                "unit", unit.getSerial(), "step_seq", step.getSeq(), "station", station.getCode(),
                "attempt", ex.getAttempt()));
        if (unit.getStatus() == UnitStatus.QUEUED) {
            unit.setStatus(UnitStatus.IN_PROCESS);
            audit.record(actor, "unit", unit.getId(), "status_changed",
                    Map.of("from", UnitStatus.QUEUED, "to", UnitStatus.IN_PROCESS));
            workOrders.onUnitProgress(unit.getWorkOrder(), actor);
        }
        return view(ex);
    }

    @Transactional(readOnly = true)
    public ExecutionView get(Long executionId) {
        return view(execution(executionId));
    }

    // ------------------------------------------------------------------ checklist
    public ExecutionView setChecklist(Long executionId, Long itemId, boolean checked, User actor) {
        StepExecution ex = workableExecution(executionId);
        ChecklistItem item = ex.getRoutingStep().getChecklist().stream()
                .filter(i -> i.getId().equals(itemId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("CHECKLIST_ITEM_NOT_FOUND",
                        "That checklist item is not part of this step."));
        ChecklistResult existing = checklistResults.findByExecutionIdAndItemId(ex.getId(), itemId).orElse(null);
        if (checked && existing == null) {
            ChecklistResult r = new ChecklistResult();
            r.setExecution(ex);
            r.setItem(item);
            r.setCheckedBy(actor);
            r.setCheckedAt(Instant.now(clock));
            checklistResults.save(r);
            audit.record(actor, "execution", ex.getId(), "checklist_checked", Map.of("item_id", itemId));
        } else if (!checked && existing != null) {
            checklistResults.delete(existing);
            audit.record(actor, "execution", ex.getId(), "checklist_unchecked", Map.of("item_id", itemId));
        }
        return view(ex);
    }

    // ------------------------------------------------------------------ parts
    public ExecutionView installPart(Long executionId, InstallPartRequest req, User actor) {
        StepExecution ex = workableExecution(executionId);
        Unit unit = ex.getUnit();

        String pnText, lot, partSerial;
        if (req.barcode() != null && !req.barcode().isBlank()) {
            LabelParser.PartLabel label = labels.parse(req.barcode());
            pnText = label.pn();
            lot = label.lot();
            partSerial = label.serial();
        } else {
            pnText = trimToNull(req.pn());
            lot = trimToNull(req.lot());
            partSerial = trimToNull(req.serial());
            if (pnText == null) {
                throw ApiException.invalid("PART_NUMBER_REQUIRED", "Scan the part label, or enter its part number.");
            }
        }
        if (lot == null) {
            throw ApiException.invalid("LOT_REQUIRED", "Part " + pnText + " needs a lot number.");
        }
        int qty = req.qty() == null ? 1 : req.qty();

        PartNumber pn = partNumbers.findByPn(pnText).filter(p -> p.isActive())
                .orElseThrow(() -> ApiException.invalid("PART_NUMBER_UNKNOWN",
                        "Part " + pnText + " is not a known part number."));
        RoutingStep step = ex.getRoutingStep();
        StepPartReq partReq = step.getPartReqs().stream()
                .filter(r -> r.getPartNumber().getId().equals(pn.getId())).findFirst()
                .orElseThrow(() -> ApiException.conflict("PART_NOT_REQUIRED",
                        "Part " + pn.getPn() + " is not installed at this step. Check the part."));

        final String lotNumber = lot;
        Lot lotRow = lots.findByPartNumberIdAndLotNumber(pn.getId(), lotNumber)
                .orElseThrow(() -> ApiException.conflict("LOT_UNKNOWN", "Lot " + lotNumber + " of part " + pn.getPn()
                        + " has not been received. Do not install it; call the material handler."));
        if (lotRow.getStatus() == LotStatus.QUARANTINED) {
            throw ApiException.conflict("LOT_QUARANTINED", "Lot " + lotNumber + " of part " + pn.getPn()
                    + " is quarantined. Do not install it; put the part in the quarantine bin.");
        }

        if (pn.getTracking() == PartTracking.LOT_AND_SERIAL) {
            if (partSerial == null) {
                throw ApiException.invalid("PART_SERIAL_REQUIRED",
                        "Part " + pn.getPn() + " is serialized. Scan the label with its serial number.");
            }
            if (qty != 1) {
                throw ApiException.invalid("SERIALIZED_QTY", "Serialized parts are installed one at a time.");
            }
            installs.activeBySerial(pn.getId(), partSerial).stream().findFirst().ifPresent(other -> {
                throw ApiException.conflict("PART_SERIAL_IN_USE", "Part " + pn.getPn() + " serial " + partSerial
                        + " is already installed in " + other.getUnit().getSerial() + ".");
            });
        }

        int installed = installs.activeAtStep(unit.getId(), step.getId()).stream()
                .filter(p -> p.getPartNumber().getId().equals(pn.getId()))
                .mapToInt(p -> p.getQty()).sum();
        if (installed + qty > partReq.getQty()) {
            throw ApiException.conflict("PART_QTY_EXCEEDED", installed >= partReq.getQty()
                    ? "All " + partReq.getQty() + " of part " + pn.getPn() + " are already installed."
                    : "Only " + (partReq.getQty() - installed) + " more of part " + pn.getPn() + " can be installed.");
        }

        PartInstall p = new PartInstall();
        p.setUnit(unit);
        p.setExecution(ex);
        p.setPartNumber(pn);
        p.setLotNumber(lot);
        p.setPartSerial(partSerial);
        p.setQty(qty);
        p.setInstalledBy(actor);
        p.setInstalledAt(Instant.now(clock));
        installs.save(p);
        units.touch(unit, p.getInstalledAt());

        Map<String, Object> data = new HashMap<>();
        data.put("unit", unit.getSerial());
        data.put("pn", pn.getPn());
        data.put("lot", lot);
        data.put("qty", qty);
        if (partSerial != null) data.put("part_serial", partSerial);
        audit.record(actor, "part_install", p.getId(), "installed", data);
        return view(ex);
    }

    /**
     * Records the removal of an installed part (rework, or a wrong scan). Only allowed while the
     * unit sits at the step that installed it with an open execution.
     */
    public ExecutionView removePart(Long installId, String reason, User actor) {
        PartInstall p = Nulls.find(installs, installId, () -> ApiException.notFound("PART_INSTALL_NOT_FOUND", "Install record " + installId + " not found."));
        if (!p.isActive()) {
            throw ApiException.conflict("PART_ALREADY_REMOVED", "That part was already removed.");
        }
        Unit unit = p.getUnit();
        requireWorkable(unit);
        RoutingStep installedAt = p.getExecution().getRoutingStep();
        if (!unit.getCurrentStep().getId().equals(installedAt.getId())) {
            throw ApiException.conflict("REMOVE_NOT_AT_STEP", "Part " + p.getPartNumber().getPn()
                    + " can only be removed at the step that installed it (" + installedAt.getStation().label() + ").");
        }
        StepExecution ex = executions.findFirstByUnitIdAndRoutingStepIdAndStatus(
                        unit.getId(), installedAt.getId(), ExecutionStatus.OPEN)
                .orElseThrow(() -> ApiException.conflict("EXECUTION_NOT_OPEN",
                        "Scan the unit at " + installedAt.getStation().label() + " before removing parts."));

        Instant now = Instant.now(clock);
        p.setRemovedAt(now);
        p.setRemovedBy(actor);
        p.setRemovedReason(reason);
        units.touch(unit, now);
        audit.record(actor, "part_install", p.getId(), "removed", Map.of(
                "unit", unit.getSerial(), "pn", p.getPartNumber().getPn(), "lot", p.getLotNumber(), "reason", reason));
        return view(ex);
    }

    // ------------------------------------------------------------------ measurements
    public MeasurementResult recordMeasurement(Long executionId, MeasurementRequest req, User actor) {
        StepExecution ex = workableExecution(executionId);
        MeasurementSpec spec = ex.getRoutingStep().getMeasurementSpecs().stream()
                .filter(s -> s.getId().equals(req.specId())).findFirst()
                .orElseThrow(() -> ApiException.notFound("MEASUREMENT_SPEC_NOT_FOUND",
                        "That measurement is not part of this step."));
        if (req.value().isNaN() || req.value().isInfinite()) {
            throw ApiException.invalid("INVALID_VALUE", "Enter a number.");
        }
        LimitResult result = spec.evaluate(req.value());
        Measurement m = new Measurement();
        m.setExecution(ex);
        m.setSpec(spec);
        m.setMeasuredValue(req.value());
        m.setResult(result);
        m.setInSpec(result != LimitResult.FAIL);
        m.setRecordedBy(actor);
        m.setRecordedAt(Instant.now(clock));
        measurements.save(m);
        audit.record(actor, "execution", ex.getId(), "measurement_recorded", Map.of(
                "spec_id", spec.getId(), "name", spec.getName(), "value", req.value(), "result", result));

        String defectNumber = null;
        String message = switch (result) {
            case PASS -> "In limits.";
            case WARN -> "Warning: outside " + spec.warnLimitsText() + ". You can still complete the step.";
            case FAIL -> null;
        };
        if (result == LimitResult.FAIL) {
            String unit = spec.getUnit() == null ? "" : " " + spec.getUnit();
            Defect d = defects.open(ex.getUnit(), DefectSource.MEASUREMENT, "Out of limits",
                    spec.getName() + " = " + req.value() + unit + ", outside hard limits " + spec.hardLimitsText() + ".",
                    ex, null, m.getId(), actor);
            defectNumber = d.getDefectNumber();
            message = "Outside hard limits (" + spec.hardLimitsText() + "). Defect " + defectNumber
                    + " opened; the unit is on hold. Place it in the hold rack.";
        }
        return new MeasurementResult(spec.getId(), spec.getName(), req.value(), result, m.isInSpec(),
                spec.getMinValue(), spec.getMaxValue(), spec.getWarnMin(), spec.getWarnMax(), defectNumber, message);
    }

    // ------------------------------------------------------------------ complete
    public CompleteResult complete(Long executionId, User actor) {
        StepExecution ex = workableExecution(executionId);
        RoutingStep step = ex.getRoutingStep();
        if (step.isTest()) {
            throw ApiException.conflict("TEST_STEP_AUTOMATED",
                    "Test steps are completed by the test station's result, not by hand.");
        }
        List<String> missing = missing(ex);
        if (!missing.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "STEP_INCOMPLETE",
                    "This step is not finished yet.", missing);
        }

        Instant now = Instant.now(clock);
        Unit unit = ex.getUnit();
        ex.setStatus(ExecutionStatus.COMPLETE);
        ex.setCompletedAt(now);
        audit.record(actor, "execution", ex.getId(), "completed",
                Map.of("unit", unit.getSerial(), "step_seq", step.getSeq()));

        Optional<RoutingStep> next = progression.advance(unit, step, actor, now);
        if (next.isPresent()) {
            RoutingStep n = next.get();
            return new CompleteResult(unit.getSerial(), unit.getStatus().name(), n.getSeq(), n.getName(),
                    n.getStation().getCode(), n.getStation().getName(),
                    "Step done. Move the unit to " + n.getStation().label() + ".");
        }
        return new CompleteResult(unit.getSerial(), UnitStatus.COMPLETE.name(), null, null, null, null,
                "Unit complete.");
    }

    // ------------------------------------------------------------------ rules
    /** Scan guard: only a unit that is queued or in process can be worked. */
    private void requireWorkable(Unit unit) {
        switch (unit.getStatus()) {
            case SCRAPPED -> throw ApiException.conflict("UNIT_SCRAPPED",
                    unit.getSerial() + " was scrapped. Do not use it.");
            case CANCELLED -> throw ApiException.conflict("UNIT_CANCELLED",
                    unit.getSerial() + " was cancelled with its work order. Do not build it.");
            case COMPLETE -> throw ApiException.conflict("UNIT_COMPLETE",
                    unit.getSerial() + " is already complete.");
            case ON_HOLD -> {
                List<String> reasons = holds.findByUnitIdAndReleasedAtIsNullOrderByIdAsc(unit.getId()).stream()
                        .map(h -> h.getSource() + ": " + h.getReason()).toList();
                throw new ApiException(HttpStatus.CONFLICT, "UNIT_ON_HOLD", unit.getSerial()
                        + " is on hold. Do not work this unit. Place it in the hold rack.", reasons);
            }
            default -> { }
        }
    }

    /**
     * Locks the execution row, then checks it is still open and still the unit's current step. The lock
     * serializes actions on one execution; the step check catches a unit moved by another transaction
     * (rework, a test result) after this one started.
     */
    private StepExecution workableExecution(Long executionId) {
        StepExecution ex = executions.lockById(executionId)
                .orElseThrow(() -> ApiException.notFound("EXECUTION_NOT_FOUND", "Execution " + executionId + " not found."));
        requireWorkable(ex.getUnit());
        RoutingStep current = ex.getUnit().getCurrentStep();
        if (ex.getStatus() != ExecutionStatus.OPEN || current == null
                || !current.getId().equals(ex.getRoutingStep().getId())) {
            throw ApiException.conflict("EXECUTION_NOT_OPEN", "This step is already "
                    + (ex.getStatus() == ExecutionStatus.OPEN ? "closed" : ex.getStatus().name().toLowerCase())
                    + ". Scan the unit again.");
        }
        return ex;
    }

    private StepExecution execution(Long id) {
        return Nulls.find(executions, id, () -> ApiException.notFound("EXECUTION_NOT_FOUND", "Execution " + id + " not found."));
    }

    private List<String> missing(StepExecution ex) {
        return view(ex).missing();
    }

    // ------------------------------------------------------------------ view
    private ExecutionView view(StepExecution ex) {
        Unit unit = ex.getUnit();
        RoutingStep step = ex.getRoutingStep();
        List<String> missing = new ArrayList<>();

        Map<Long, ChecklistResult> checked = checklistResults.findByExecutionId(ex.getId()).stream()
                .collect(Collectors.toMap(r -> r.getItem().getId(), r -> r));
        List<ChecklistLine> checklist = step.getChecklist().stream().map(i -> {
            ChecklistResult r = checked.get(i.getId());
            if (i.isRequired() && r == null) missing.add("Checklist: " + i.getText());
            return new ChecklistLine(i.getId(), i.getSeq(), i.getText(), i.isRequired(), r != null,
                    r == null ? null : r.getCheckedBy().getUsername(), r == null ? null : r.getCheckedAt());
        }).toList();

        List<PartInstall> active = installs.activeAtStep(unit.getId(), step.getId());
        List<PartLine> parts = step.getPartReqs().stream().map(req -> {
            List<InstallInfo> infos = active.stream()
                    .filter(p -> p.getPartNumber().getId().equals(req.getPartNumber().getId()))
                    .map(ExecutionService::installInfo).toList();
            int qty = infos.stream().mapToInt(i -> i.qty()).sum();
            if (qty < req.getQty()) {
                missing.add("Part " + req.getPartNumber().getPn() + ": " + qty + " of " + req.getQty() + " installed");
            }
            return new PartLine(req.getPartNumber().getId(), req.getPartNumber().getPn(),
                    req.getPartNumber().getDescription(), req.getQty(), qty, infos);
        }).toList();

        Map<Long, Measurement> latest = new HashMap<>();
        measurements.findByExecutionIdOrderByIdAsc(ex.getId()).forEach(m -> latest.put(m.getSpec().getId(), m));
        List<MeasurementLine> meas = step.getMeasurementSpecs().stream().map(s -> {
            Measurement m = latest.get(s.getId());
            boolean waived = m != null && m.getWaivedByDefectId() != null;
            if (s.isRequired() && m == null) missing.add("Measurement: " + s.getName());
            if (m != null && m.getResult() == LimitResult.FAIL && !waived) {
                missing.add("Measurement: " + s.getName() + " is outside hard limits");
            }
            return new MeasurementLine(s.getId(), s.getName(), s.getUnit(), s.getMinValue(), s.getMaxValue(),
                    s.getWarnMin(), s.getWarnMax(), s.isRequired(), m == null ? null : m.getMeasuredValue(),
                    m == null ? null : m.getResult(), m == null ? null : m.isInSpec(), waived,
                    m == null ? null : m.getRecordedBy().getUsername(), m == null ? null : m.getRecordedAt());
        }).toList();

        Station station = step.getStation();
        return new ExecutionView(ex.getId(), ex.getAttempt(), ex.getStatus(), ex.getStartedAt(),
                new UnitInfo(unit.getSerial(), unit.getStatus().name(), unit.getWorkOrder().getWoNumber(),
                        unit.getWorkOrder().getProduct().getPn()),
                new StepInfo(step.getId(), step.getSeq(), unit.getRouting().getSteps().size(), step.getName(),
                        step.getInstructions(), step.isTest(), station.getId(), station.getCode(), station.getName()),
                checklist, parts, meas, missing.isEmpty() && !step.isTest(), missing);
    }

    public static InstallInfo installInfo(PartInstall p) {
        return new InstallInfo(p.getId(), p.getPartNumber().getPn(), p.getLotNumber(), p.getPartSerial(), p.getQty(),
                p.getInstalledBy().getUsername(), p.getInstalledAt(), p.getRemovedAt(),
                p.getRemovedBy() == null ? null : p.getRemovedBy().getUsername(), p.getRemovedReason());
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
