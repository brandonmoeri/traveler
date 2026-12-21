package com.traveler.mes.workorder;

import static com.traveler.mes.workorder.WorkOrderDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.hold.HoldService;
import com.traveler.mes.live.LiveUpdates;
import com.traveler.mes.reference.Product;
import com.traveler.mes.reference.ReferenceDataService;
import com.traveler.mes.routing.Routing;
import com.traveler.mes.routing.RoutingRepository;
import com.traveler.mes.routing.RoutingStatus;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitRepository;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work-order lifecycle: DRAFT → RELEASED → CLOSED, plus CANCELLED.
 * <ul>
 *   <li>Cancel: only before any unit has started. Its units are cancelled.</li>
 *   <li>Close early: queued units are cancelled; units in progress finish normally, then it closes.</li>
 *   <li>Quantity: up creates units; down cancels queued units (newest first), never started ones only.</li>
 *   <li>CLOSED is set automatically once every unit is complete, scrapped or cancelled. It stays closed:
 *       a unit reworked afterwards still finishes its work.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional
public class WorkOrderService {
    private static final Set<UnitStatus> DONE = EnumSet.of(UnitStatus.COMPLETE, UnitStatus.SCRAPPED, UnitStatus.CANCELLED);

    private final WorkOrderRepository workOrders;
    private final RoutingRepository routings;
    private final UnitRepository units;
    private final UnitService unitService;
    private final ObjectProvider<HoldService> holds; // HoldService depends on this service
    private final ReferenceDataService reference;
    private final SerialNumberService serials;
    private final AuditService audit;
    private final LiveUpdates live;
    private final Clock clock;

    public WorkOrderView create(CreateRequest req, User actor) {
        Product product = reference.product(req.productId());
        WorkOrder wo = new WorkOrder();
        wo.setWoNumber(serials.nextWorkOrderNumber());
        wo.setProduct(product);
        wo.setQuantity(req.quantity());
        wo.setStatus(WorkOrderStatus.DRAFT);
        wo.setCreatedBy(actor);
        wo.setCreatedAt(Instant.now(clock));
        workOrders.save(wo);
        audit.record(actor, "work_order", wo.getId(), "created",
                Map.of("wo_number", wo.getWoNumber(), "product", product.getPn(), "quantity", req.quantity()));
        return view(wo, List.of());
    }

    /** Pins the product's released routing and creates the units, queued at step 1. */
    public WorkOrderView release(Long id, User actor) {
        WorkOrder wo = workOrder(id);
        if (wo.getStatus() != WorkOrderStatus.DRAFT) {
            throw ApiException.conflict("WORK_ORDER_NOT_DRAFT", wo.getWoNumber() + " is " + wo.getStatus() + ".");
        }
        Product product = wo.getProduct();
        Routing routing = routings.findByProductIdAndStatus(product.getId(), RoutingStatus.RELEASED)
                .orElseThrow(() -> ApiException.conflict("NO_RELEASED_ROUTING",
                        "Product " + product.getPn() + " has no released routing."));
        Instant now = Instant.now(clock);
        wo.setRouting(routing);
        wo.setStatus(WorkOrderStatus.RELEASED);
        wo.setReleasedBy(actor);
        wo.setReleasedAt(now);
        List<Unit> created = createUnits(wo, wo.getQuantity(), now);
        audit.record(actor, "work_order", wo.getId(), "released", Map.of(
                "routing_id", routing.getId(), "routing_version", routing.getVersion(), "quantity", wo.getQuantity(),
                "first_serial", created.get(0).getSerial(), "last_serial", created.get(created.size() - 1).getSerial()));
        live.workOrderChanged(wo);
        return view(wo, units.findByWorkOrderIdOrderBySerial(wo.getId()));
    }

    public WorkOrderView changeQuantity(Long id, QuantityRequest req, User actor) {
        WorkOrder wo = workOrder(id);
        int from = wo.getQuantity();
        int to = req.quantity();
        switch (wo.getStatus()) {
            case DRAFT -> wo.setQuantity(to);
            case RELEASED -> {
                if (wo.isClosedEarly()) {
                    throw ApiException.conflict("WORK_ORDER_CLOSING", wo.getWoNumber() + " was closed early.");
                }
                Instant now = Instant.now(clock);
                if (to > from) {
                    createUnits(wo, to - from, now);
                } else if (to < from) {
                    List<Unit> queued = units.findByWorkOrderIdAndStatusOrderBySerialDesc(wo.getId(), UnitStatus.QUEUED);
                    int remove = from - to;
                    if (queued.size() < remove) {
                        throw ApiException.conflict("NOT_ENOUGH_QUEUED_UNITS", "Only " + queued.size()
                                + " unit(s) are still queued, so the quantity can go down to " + (from - queued.size()) + " at most.");
                    }
                    queued.subList(0, remove).forEach(u -> cancelUnit(u, "Quantity reduced to " + to, actor, now));
                }
                wo.setQuantity(to);
            }
            default -> throw ApiException.conflict("WORK_ORDER_NOT_OPEN", wo.getWoNumber() + " is " + wo.getStatus() + ".");
        }
        audit.record(actor, "work_order", wo.getId(), "quantity_changed", Map.of("from", from, "to", to));
        live.workOrderChanged(wo);
        return view(wo, units.findByWorkOrderIdOrderBySerial(wo.getId()));
    }

    public WorkOrderView cancel(Long id, ReasonRequest req, User actor) {
        WorkOrder wo = workOrder(id);
        if (wo.getStatus() != WorkOrderStatus.DRAFT && wo.getStatus() != WorkOrderStatus.RELEASED) {
            throw ApiException.conflict("WORK_ORDER_NOT_OPEN", wo.getWoNumber() + " is " + wo.getStatus() + ".");
        }
        if (units.anyStarted(wo.getId())) {
            throw ApiException.conflict("WORK_ORDER_STARTED",
                    "Units of " + wo.getWoNumber() + " have started. Close it early instead.");
        }
        Instant now = Instant.now(clock);
        for (Unit u : units.findByWorkOrderIdOrderBySerial(wo.getId())) {
            if (!DONE.contains(u.getStatus())) cancelUnit(u, "Work order cancelled", actor, now);
        }
        wo.setStatus(WorkOrderStatus.CANCELLED);
        wo.setClosedBy(actor);
        wo.setClosedAt(now);
        wo.setCloseReason(req.reason());
        audit.record(actor, "work_order", wo.getId(), "cancelled", Map.of("reason", req.reason()));
        live.workOrderChanged(wo);
        return view(wo, units.findByWorkOrderIdOrderBySerial(wo.getId()));
    }

    public WorkOrderView closeEarly(Long id, ReasonRequest req, User actor) {
        WorkOrder wo = workOrder(id);
        if (wo.getStatus() != WorkOrderStatus.RELEASED) {
            throw ApiException.conflict("WORK_ORDER_NOT_RELEASED", wo.getWoNumber() + " is " + wo.getStatus() + ".");
        }
        Instant now = Instant.now(clock);
        List<Unit> queued = units.findByWorkOrderIdAndStatusOrderBySerialDesc(wo.getId(), UnitStatus.QUEUED);
        queued.forEach(u -> cancelUnit(u, "Work order closed early", actor, now));
        wo.setClosedEarly(true);
        wo.setClosedBy(actor);
        wo.setCloseReason(req.reason());
        audit.record(actor, "work_order", wo.getId(), "closed_early",
                Map.of("reason", req.reason(), "units_cancelled", queued.size()));
        live.workOrderChanged(wo);
        onUnitProgress(wo, actor);
        return view(wo, units.findByWorkOrderIdOrderBySerial(wo.getId()));
    }

    /** Called whenever a unit finishes, is scrapped or cancelled: closes the work order when nothing is left open. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUnitProgress(WorkOrder wo, User actor) {
        if (wo.getStatus() != WorkOrderStatus.RELEASED) return;
        if (units.countOpenInWorkOrder(wo.getId(), DONE) == 0) {
            wo.setStatus(WorkOrderStatus.CLOSED);
            wo.setClosedAt(Instant.now(clock));
            audit.record(actor, "work_order", wo.getId(), "closed", Map.of("early", wo.isClosedEarly()));
            live.workOrderChanged(wo);
        }
    }

    @Transactional(readOnly = true)
    public List<WorkOrderView> list() {
        return workOrders.findAllByOrderByIdDesc().stream().map(wo -> {
            Map<UnitStatus, Long> counts = new EnumMap<>(UnitStatus.class);
            units.countByStatus(wo.getId()).forEach(r -> counts.put((UnitStatus) r[0], (Long) r[1]));
            return build(wo, counts, null, null, null);
        }).toList();
    }

    @Transactional(readOnly = true)
    public WorkOrderView get(Long id) {
        WorkOrder wo = workOrder(id);
        return view(wo, units.findByWorkOrderIdOrderBySerial(wo.getId()));
    }

    // ------------------------------------------------------------------ helpers
    private List<Unit> createUnits(WorkOrder wo, int count, Instant now) {
        Product product = wo.getProduct();
        List<Unit> created = new ArrayList<>(count);
        for (String serial : serials.nextUnitSerials(product.getId(), product.getSerialPrefix(), count)) {
            Unit u = new Unit();
            u.setSerial(serial);
            u.setWorkOrder(wo);
            u.setRouting(wo.getRouting());
            u.setCurrentStep(wo.getRouting().firstStep());
            u.setStatus(UnitStatus.QUEUED);
            u.setStepEnteredAt(now);
            u.setCreatedAt(now);
            u.setUpdatedAt(now);
            created.add(u);
        }
        units.saveAll(created);
        return created;
    }

    private void cancelUnit(Unit u, String reason, User actor, Instant now) {
        UnitStatus before = u.getStatus();
        if (before == UnitStatus.ON_HOLD) holds.getObject().releaseAll(u, reason, actor);
        u.setStatus(UnitStatus.CANCELLED);
        u.setCurrentStep(null);
        u.setStepEnteredAt(null);
        unitService.touch(u, now);
        audit.record(actor, "unit", u.getId(), "status_changed", Map.of("from", before, "to", UnitStatus.CANCELLED,
                "reason", reason));
    }

    private WorkOrder workOrder(Long id) {
        return Nulls.find(workOrders, id, () -> ApiException.notFound("WORK_ORDER_NOT_FOUND", "Work order " + id + " not found."));
    }

    private WorkOrderView view(WorkOrder wo, List<Unit> us) {
        Map<UnitStatus, Long> counts = us.stream()
                .collect(Collectors.groupingBy(u -> u.getStatus(), () -> new EnumMap<>(UnitStatus.class), Collectors.counting()));
        List<UnitRow> rows = us.stream().map(u -> new UnitRow(u.getSerial(), u.getStatus(),
                u.getCurrentStep() == null ? null : u.getCurrentStep().getSeq(),
                u.getCurrentStep() == null ? null : u.getCurrentStep().getName(),
                u.getCurrentStep() == null ? null : u.getCurrentStep().getStation().getCode())).toList();
        return build(wo, counts, rows,
                us.stream().map(u -> u.getSerial()).min(Comparator.naturalOrder()).orElse(null),
                us.stream().map(u -> u.getSerial()).max(Comparator.naturalOrder()).orElse(null));
    }

    private WorkOrderView build(WorkOrder wo, Map<UnitStatus, Long> counts, List<UnitRow> rows, String first, String last) {
        Routing r = wo.getRouting();
        return new WorkOrderView(wo.getId(), wo.getWoNumber(), wo.getProduct().getId(), wo.getProduct().getPn(),
                wo.getProduct().getName(), r == null ? null : r.getId(), r == null ? null : r.getVersion(),
                wo.getQuantity(), wo.getStatus(), name(wo.getCreatedBy()), wo.getCreatedAt(), name(wo.getReleasedBy()),
                wo.getReleasedAt(), wo.isClosedEarly(), name(wo.getClosedBy()), wo.getClosedAt(), wo.getCloseReason(),
                first, last, counts, rows);
    }

    private static String name(User u) {
        return u == null ? null : u.getUsername();
    }
}
