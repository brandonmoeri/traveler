package com.traveler.mes.routing;

import static com.traveler.mes.routing.RoutingDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.reference.*;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Routing lifecycle: DRAFT (editable) → RELEASED (frozen; used by new work orders) → OBSOLETE
 * (replaced by a newer release; units already built on it keep using it).
 * At most one DRAFT and one RELEASED routing exist per product.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class RoutingService {
    private final RoutingRepository routings;
    private final StationRepository stations;
    private final PartNumberRepository partNumbers;
    private final ReferenceDataService reference;
    private final AuditService audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<RoutingView> list(Long productId) {
        List<Routing> found = productId == null
                ? routings.findAllByOrderByProductIdAscVersionDesc()
                : routings.findByProductIdOrderByVersionDesc(productId);
        return found.stream().map(RoutingDtos::view).toList();
    }

    @Transactional(readOnly = true)
    public RoutingView get(Long id) {
        return view(routing(id));
    }

    public RoutingView createDraft(CreateRoutingRequest req, User actor) {
        Product product = reference.product(req.productId());
        Routing r = newDraft(product, actor);
        audit.record(actor, "routing", r.getId(), "draft_created", Map.of("version", r.getVersion()));
        return view(r);
    }

    public RoutingView update(Long id, UpdateRoutingRequest req, User actor) {
        Routing r = routing(id);
        requireDraft(r);
        r.getSteps().clear();
        routings.flush(); // delete old step rows before inserting new ones (unique routing_id, seq)
        for (StepInput in : req.steps()) {
            r.addStep(buildStep(in));
        }
        if (req.maxReworkLoops() != null) r.setMaxReworkLoops(req.maxReworkLoops());
        routings.flush(); // assign ids so the response can reference steps, items and specs
        audit.record(actor, "routing", r.getId(), "draft_updated", Map.of("steps", r.getSteps().size()));
        return view(r);
    }

    public RoutingView release(Long id, User actor) {
        Routing r = routing(id);
        requireDraft(r);
        if (r.getSteps().isEmpty()) {
            throw ApiException.invalid("ROUTING_EMPTY", "A routing needs at least one step before release.");
        }
        routings.findByProductIdAndStatus(r.getProduct().getId(), RoutingStatus.RELEASED).ifPresent(old -> {
            old.setStatus(RoutingStatus.OBSOLETE);
            audit.record(actor, "routing", old.getId(), "obsoleted", Map.of("replaced_by", r.getId()));
        });
        routings.flush(); // keep "one released per product" true at every statement
        r.setStatus(RoutingStatus.RELEASED);
        r.setReleasedAt(Instant.now(clock));
        audit.record(actor, "routing", r.getId(), "released", Map.of("version", r.getVersion()));
        return view(r);
    }

    /** Copies any routing into a new DRAFT version of the same product. */
    public RoutingView newVersion(Long id, User actor) {
        Routing source = routing(id);
        Routing draft = newDraft(source.getProduct(), actor);
        draft.setMaxReworkLoops(source.getMaxReworkLoops());
        for (RoutingStep s : source.getSteps()) {
            draft.addStep(copy(s));
        }
        routings.flush();
        audit.record(actor, "routing", draft.getId(), "draft_created",
                Map.of("version", draft.getVersion(), "copied_from", source.getId()));
        return view(draft);
    }

    // ------------------------------------------------------------------ helpers
    private Routing newDraft(Product product, User actor) {
        if (routings.existsByProductIdAndStatus(product.getId(), RoutingStatus.DRAFT)) {
            throw ApiException.conflict("DRAFT_EXISTS",
                    "Product " + product.getPn() + " already has a draft routing. Edit or release it first.");
        }
        Routing r = new Routing();
        r.setProduct(product);
        r.setVersion(routings.maxVersion(product.getId()) + 1);
        r.setStatus(RoutingStatus.DRAFT);
        r.setCreatedBy(actor);
        r.setCreatedAt(Instant.now(clock));
        return routings.save(r);
    }

    private RoutingStep buildStep(StepInput in) {
        Supplier<ApiException> noStation = () -> ApiException.invalid("STATION_NOT_FOUND",
                "Station " + in.stationId() + " does not exist or is inactive.");
        Station station = Nulls.find(stations, in.stationId(), noStation);
        if (!station.isActive()) throw noStation.get();
        if (in.test() != (station.getKind() == StationKind.TEST)) {
            throw ApiException.invalid("TEST_STEP_STATION_MISMATCH", in.test()
                    ? "Test step '" + in.name() + "' must be at a TEST station."
                    : "Step '" + in.name() + "' is at a TEST station, so it must be marked as a test step.");
        }
        RoutingStep step = new RoutingStep();
        step.setStation(station);
        step.setName(in.name());
        step.setInstructions(in.instructions());
        step.setTest(in.test());

        int seq = 0;
        for (ChecklistInput c : nullSafe(in.checklist())) {
            ChecklistItem item = new ChecklistItem();
            item.setStep(step);
            item.setSeq(++seq);
            item.setText(c.text());
            item.setRequired(c.required() == null || c.required());
            step.getChecklist().add(item);
        }
        Set<Long> seenParts = new HashSet<>();
        for (PartReqInput p : nullSafe(in.parts())) {
            if (!seenParts.add(p.partNumberId())) {
                throw ApiException.invalid("DUPLICATE_PART_REQ",
                        "Step '" + in.name() + "' lists part " + p.partNumberId() + " twice; combine the quantities.");
            }
            Supplier<ApiException> noPart = () -> ApiException.invalid("PART_NUMBER_NOT_FOUND",
                    "Part number " + p.partNumberId() + " does not exist or is inactive.");
            PartNumber pn = Nulls.find(partNumbers, p.partNumberId(), noPart);
            if (!pn.isActive()) throw noPart.get();
            StepPartReq req = new StepPartReq();
            req.setStep(step);
            req.setPartNumber(pn);
            req.setQty(p.qty());
            step.getPartReqs().add(req);
        }
        for (MeasurementInput m : nullSafe(in.measurements())) {
            validateLimits(m);
            MeasurementSpec spec = new MeasurementSpec();
            spec.setStep(step);
            spec.setName(m.name());
            spec.setUnit(m.unit());
            spec.setMinValue(m.min());
            spec.setMaxValue(m.max());
            spec.setWarnMin(m.warnMin());
            spec.setWarnMax(m.warnMax());
            spec.setRequired(m.required() == null || m.required());
            step.getMeasurementSpecs().add(spec);
        }
        return step;
    }

    private RoutingStep copy(RoutingStep s) {
        return buildStep(new StepInput(s.getStation().getId(), s.getName(), s.getInstructions(), s.isTest(),
                s.getChecklist().stream().map(c -> new ChecklistInput(c.getText(), c.isRequired())).toList(),
                s.getPartReqs().stream().map(p -> new PartReqInput(p.getPartNumber().getId(), p.getQty())).toList(),
                s.getMeasurementSpecs().stream().map(m -> new MeasurementInput(m.getName(), m.getUnit(),
                        m.getMinValue(), m.getMaxValue(), m.getWarnMin(), m.getWarnMax(), m.isRequired())).toList()));
    }

    private static void validateLimits(MeasurementInput m) {
        String name = "Measurement '" + m.name() + "': ";
        if (m.min() != null && m.max() != null && m.min() > m.max()) {
            throw ApiException.invalid("INVALID_LIMITS", name + "min is greater than max.");
        }
        if (m.warnMin() != null && m.warnMax() != null && m.warnMin() > m.warnMax()) {
            throw ApiException.invalid("INVALID_LIMITS", name + "warn_min is greater than warn_max.");
        }
        if ((m.warnMin() != null && ((m.min() != null && m.warnMin() < m.min()) || (m.max() != null && m.warnMin() > m.max())))
                || (m.warnMax() != null && ((m.max() != null && m.warnMax() > m.max()) || (m.min() != null && m.warnMax() < m.min())))) {
            throw ApiException.invalid("INVALID_LIMITS", name + "warning limits must lie inside the hard limits.");
        }
    }

    private static <T> List<T> nullSafe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private void requireDraft(Routing r) {
        if (r.getStatus() != RoutingStatus.DRAFT) {
            throw ApiException.conflict("ROUTING_NOT_DRAFT",
                    "Routing v" + r.getVersion() + " is " + r.getStatus() + " and cannot be changed. Create a new version.");
        }
    }

    private Routing routing(Long id) {
        return Nulls.find(routings, id, () -> ApiException.notFound("ROUTING_NOT_FOUND", "Routing " + id + " not found."));
    }
}
