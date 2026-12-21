package com.traveler.mes.trace;

import static com.traveler.mes.trace.TraceDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.defect.Defect;
import com.traveler.mes.defect.DefectService;
import com.traveler.mes.defect.DefectSource;
import com.traveler.mes.execution.PartInstall;
import com.traveler.mes.execution.PartInstallRepository;
import com.traveler.mes.hold.Hold;
import com.traveler.mes.hold.HoldRepository;
import com.traveler.mes.hold.HoldService;
import com.traveler.mes.hold.HoldSource;
import com.traveler.mes.reference.PartNumber;
import com.traveler.mes.reference.PartNumberRepository;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.SerialNumberService;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Workflow 4: find every unit containing a part lot, hold them in one action, then resolve each unit. */
@Service
@RequiredArgsConstructor
@Transactional
public class TraceService {
    private final PartNumberRepository partNumbers;
    private final PartInstallRepository installs;
    private final HoldRepository holdRepo;
    private final HoldService holds;
    private final DefectService defects;
    private final TraceActionRepository actions;
    private final SerialNumberService numbers;
    private final AuditService audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public TraceSearchResult search(String pnText, String lot) {
        PartNumber pn = partNumber(pnText);
        List<TraceUnitRow> rows = rows(pn, lot.trim()).values().stream().map(a -> a.row()).toList();
        return new TraceSearchResult(pn.getPn(), pn.getDescription(), lot.trim(), rows.size(), rows);
    }

    public TraceActionView hold(TraceHoldRequest req, User actor) {
        return hold(req, null, actor, true).orElseThrow();
    }

    /** As {@link #hold}, but returns empty instead of failing when no unit needs holding (lot quarantine). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Optional<TraceActionView> holdIfAny(TraceHoldRequest req, com.traveler.mes.lot.Lot lot, User actor) {
        return hold(req, lot, actor, false);
    }

    private Optional<TraceActionView> hold(TraceHoldRequest req, com.traveler.mes.lot.Lot lot, User actor,
                                           boolean failIfNone) {
        PartNumber pn = partNumber(req.pn());
        String lotNumber = req.lot().trim();
        Map<String, Agg> found = rows(pn, lotNumber);

        List<Unit> selected = new ArrayList<>();
        if (req.serials() != null && !req.serials().isEmpty()) {
            List<String> unknown = req.serials().stream().filter(s -> !found.containsKey(s)).toList();
            if (!unknown.isEmpty()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NOT_IN_TRACE",
                        "Some units do not contain " + pn.getPn() + " lot " + lotNumber + ".", unknown);
            }
            for (String s : new LinkedHashSet<>(req.serials())) {
                Unit u = found.get(s).unit;
                if (u.getStatus() != UnitStatus.SCRAPPED) selected.add(u);
            }
        } else {
            boolean includeComplete = Boolean.TRUE.equals(req.includeComplete());
            for (Agg a : found.values()) {
                UnitStatus st = a.unit.getStatus();
                boolean complete = st == UnitStatus.COMPLETE || (st == UnitStatus.ON_HOLD && a.unit.getCurrentStep() == null);
                if (a.activeQty > 0 && st != UnitStatus.SCRAPPED && (includeComplete || !complete)) selected.add(a.unit);
            }
        }
        if (selected.isEmpty()) {
            if (!failIfNone) return Optional.empty();
            throw ApiException.invalid("NOTHING_TO_HOLD", "No eligible units to hold for " + pn.getPn() + " lot " + lotNumber + ".");
        }

        TraceAction t = new TraceAction();
        t.setTraceNumber(numbers.nextNumber("trace_action", "T-%05d"));
        t.setPartNumber(pn);
        t.setLotNumber(lotNumber);
        t.setLot(lot);
        t.setReason(req.reason());
        t.setStatus(TraceAction.Status.OPEN);
        t.setUnitCount(selected.size());
        t.setCreatedBy(actor);
        t.setCreatedAt(Instant.now(clock));
        actions.save(t);
        for (Unit u : selected) {
            Hold h = holds.place(u, HoldSource.TRACE,
                    "Trace " + t.getTraceNumber() + ": " + pn.getPn() + " lot " + lotNumber + ". " + req.reason(), actor, null, t.getId());
            TraceActionUnit tu = new TraceActionUnit();
            tu.setTraceAction(t);
            tu.setUnit(u);
            tu.setHold(h);
            tu.setOutcome(TraceOutcome.PENDING);
            t.getUnits().add(tu);
        }
        audit.record(actor, "trace_action", t.getId(), "units_held", Map.of("pn", pn.getPn(), "lot", lotNumber,
                "units", selected.stream().map(u -> u.getSerial()).toList(), "reason", req.reason()));
        return Optional.of(view(t));
    }

    /** Marks one traced unit CLEARED (hold released) or AFFECTED (hold released, defect opened). */
    public TraceActionView resolve(Long actionId, String serial, ResolveRequest req, User actor) {
        TraceAction t = action(actionId);
        TraceActionUnit tu = t.getUnits().stream().filter(x -> x.getUnit().getSerial().equals(serial)).findFirst()
                .orElseThrow(() -> ApiException.notFound("UNIT_NOT_IN_TRACE", serial + " is not part of trace " + t.getTraceNumber() + "."));
        if (tu.getOutcome() != TraceOutcome.PENDING) {
            throw ApiException.conflict("TRACE_UNIT_RESOLVED", serial + " was already marked " + tu.getOutcome().name().toLowerCase() + ".");
        }
        if (req.outcome() == TraceOutcome.PENDING) {
            throw ApiException.invalid("INVALID_OUTCOME", "Mark the unit CLEARED or AFFECTED.");
        }
        Unit unit = tu.getUnit();
        if (req.outcome() == TraceOutcome.AFFECTED && unit.getStatus() != UnitStatus.SCRAPPED) {
            // The defect hold goes on before the trace hold comes off, so the unit never leaves hold.
            Defect d = defects.open(unit, DefectSource.TRACE, "Lot trace",
                    "Contains " + t.getPartNumber().getPn() + " lot " + t.getLotNumber() + " (trace " + t.getTraceNumber()
                            + "): " + req.notes(), null, null, null, actor);
            tu.setDefect(d);
        }
        if (tu.getHold() != null && tu.getHold().isActive()) {
            holds.release(tu.getHold(), t.getTraceNumber() + " " + req.outcome().name().toLowerCase() + ": " + req.notes(), actor);
        }
        tu.setOutcome(req.outcome());
        tu.setNotes(req.notes());
        tu.setDecidedBy(actor);
        tu.setDecidedAt(Instant.now(clock));
        audit.record(actor, "trace_action", t.getId(), "unit_resolved", Map.of("unit", serial,
                "outcome", req.outcome(), "notes", req.notes()));
        if (t.getUnits().stream().noneMatch(x -> x.getOutcome() == TraceOutcome.PENDING)) {
            t.setStatus(TraceAction.Status.CLOSED);
            audit.record(actor, "trace_action", t.getId(), "closed", Map.of());
        }
        return view(t);
    }

    @Transactional(readOnly = true)
    public List<TraceActionView> list() {
        return actions.findAllByOrderByIdDesc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public TraceActionView get(Long id) {
        return view(action(id));
    }

    // ------------------------------------------------------------------ helpers
    private static final class Agg {
        final Unit unit;
        int activeQty, removedQty;
        Instant first;
        boolean onTraceHold;

        Agg(Unit unit) {
            this.unit = unit;
        }

        TraceUnitRow row() {
            RoutingStep s = unit.getCurrentStep();
            return new TraceUnitRow(unit.getSerial(), unit.getStatus().name(), unit.getWorkOrder().getWoNumber(),
                    s == null ? null : s.getSeq(), s == null ? null : s.getName(),
                    s == null ? null : s.getStation().getCode(), activeQty, removedQty, activeQty > 0, first, onTraceHold);
        }
    }

    private Map<String, Agg> rows(PartNumber pn, String lot) {
        Map<String, Agg> bySerial = new TreeMap<>();
        for (PartInstall p : installs.findByLot(pn.getId(), lot)) {
            Agg a = bySerial.computeIfAbsent(p.getUnit().getSerial(), k -> new Agg(p.getUnit()));
            if (p.isActive()) a.activeQty += p.getQty(); else a.removedQty += p.getQty();
            if (a.first == null || p.getInstalledAt().isBefore(a.first)) a.first = p.getInstalledAt();
        }
        for (Agg a : bySerial.values()) {
            a.onTraceHold = holdRepo.findByUnitIdAndReleasedAtIsNullOrderByIdAsc(a.unit.getId()).stream()
                    .anyMatch(h -> h.getSource() == HoldSource.TRACE);
        }
        return bySerial;
    }

    private PartNumber partNumber(String pn) {
        return partNumbers.findByPn(pn.trim())
                .orElseThrow(() -> ApiException.notFound("PART_NUMBER_NOT_FOUND", "Part number " + pn + " not found."));
    }

    private TraceAction action(Long id) {
        return Nulls.find(actions, id, () -> ApiException.notFound("TRACE_NOT_FOUND", "Trace " + id + " not found."));
    }

    private TraceActionView view(TraceAction t) {
        return new TraceActionView(t.getId(), t.getTraceNumber(), t.getPartNumber().getPn(), t.getLotNumber(),
                t.getReason(), t.getStatus().name(), t.getUnitCount(), t.getCreatedBy().getUsername(), t.getCreatedAt(),
                t.getUnits().stream().map(u -> new TraceActionUnitView(u.getUnit().getSerial(),
                        u.getUnit().getStatus().name(), u.getOutcome(), u.getHold() == null ? null : u.getHold().getId(),
                        u.getHold() != null && u.getHold().isActive(), u.getNotes(),
                        u.getDefect() == null ? null : u.getDefect().getDefectNumber(),
                        u.getDecidedBy() == null ? null : u.getDecidedBy().getUsername(), u.getDecidedAt())).toList());
    }
}
