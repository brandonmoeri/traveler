package com.traveler.mes.unit;

import static com.traveler.mes.unit.UnitDtos.*;

import com.traveler.mes.common.ApiException;
import com.traveler.mes.execution.*;
import com.traveler.mes.hold.HoldDtos.HoldView;
import com.traveler.mes.hold.HoldRepository;
import com.traveler.mes.live.LiveUpdates;
import com.traveler.mes.routing.RoutingStep;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UnitService {
    public static final int DEFAULT_PAGE = 100;
    public static final int MAX_PAGE = 500;

    private final UnitRepository units;
    private final StepExecutionRepository executions;
    private final PartInstallRepository installs;
    private final MeasurementRepository measurements;
    private final HoldRepository holds;
    private final EntityManager em;
    private final LiveUpdates live;

    public Unit bySerial(String serial) {
        return units.findBySerial(serial)
                .orElseThrow(() -> ApiException.notFound("UNIT_NOT_FOUND", "No unit with serial " + serial + "."));
    }

    /**
     * Marks the unit changed and forces its optimistic-lock version up, even if no column changed.
     * Any concurrent transaction that also touched this unit then fails with CONCURRENT_MODIFICATION.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void touch(Unit unit, Instant now) {
        unit.setUpdatedAt(now);
        em.lock(unit, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        live.unitChanged(unit);
    }

    /**
     * Keyset ("cursor") pagination ordered by unit id, so a page costs the same at unit 100 or 100,000 and
     * new units never shift pages a client has already read. The cursor is opaque to clients.
     */
    public UnitPage search(UnitStatus status, Long stationId, Long workOrderId, String q, String cursor, Integer limit) {
        int size = limit == null ? DEFAULT_PAGE : limit;
        if (size < 1 || size > MAX_PAGE) {
            throw ApiException.invalid("BAD_LIMIT", "limit must be between 1 and " + MAX_PAGE + ".");
        }
        Long after = decodeCursor(cursor);
        Specification<Unit> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (stationId != null) p.add(cb.equal(root.get("currentStep").get("station").get("id"), stationId));
            if (workOrderId != null) p.add(cb.equal(root.get("workOrder").get("id"), workOrderId));
            if (q != null && !q.isBlank()) p.add(cb.like(cb.upper(root.get("serial")), "%" + q.trim().toUpperCase() + "%"));
            if (after != null) p.add(cb.greaterThan(root.get("id"), after));
            return cb.and(p.toArray(Predicate[]::new));
        };
        List<Unit> rows = units.findAll(spec, PageRequest.of(0, size + 1, Sort.by("id"))).getContent();
        boolean more = rows.size() > size;
        List<Unit> page = more ? rows.subList(0, size) : rows;
        String next = more ? encodeCursor(page.get(page.size() - 1).getId()) : null;
        return new UnitPage(page.stream().map(UnitService::summary).toList(), next);
    }

    static String encodeCursor(long id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("u:" + id).getBytes(StandardCharsets.US_ASCII));
    }

    static Long decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String s = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII);
            if (!s.startsWith("u:")) throw new IllegalArgumentException();
            return Long.parseLong(s.substring(2));
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("BAD_CURSOR", "That page cursor is not valid. Start again from the first page.");
        }
    }

    public List<UnitSummary> queue(Long stationId) {
        return units.queueAtStation(stationId).stream().map(UnitService::summary).toList();
    }

    public UnitTraveler traveler(String serial) {
        Unit unit = bySerial(serial);
        List<StepExecution> execs = executions.findByUnitIdOrderByIdAsc(unit.getId());
        Map<Long, List<StepExecution>> byStep = execs.stream()
                .collect(Collectors.groupingBy(e -> e.getRoutingStep().getId()));

        List<StepHistory> steps = unit.getRouting().getSteps().stream().map(s -> new StepHistory(
                s.getId(), s.getSeq(), s.getName(), s.getStation().getCode(), s.isTest(),
                unit.getCurrentStep() != null && unit.getCurrentStep().getId().equals(s.getId()),
                byStep.getOrDefault(s.getId(), List.of()).stream().map(this::history).toList())).toList();

        return new UnitTraveler(summary(unit), unit.getRouting().getVersion(), steps,
                installs.findByUnitIdOrderByIdAsc(unit.getId()).stream().map(ExecutionService::installInfo).toList(),
                holds.findByUnitIdOrderByIdAsc(unit.getId()).stream().map(HoldView::of).toList());
    }

    private ExecutionHistory history(StepExecution e) {
        return new ExecutionHistory(e.getId(), e.getAttempt(), e.getStatus(),
                e.getOperator() == null ? "system" : e.getOperator().getUsername(),
                e.getStation().getCode(), e.getStartedAt(), e.getCompletedAt(),
                measurements.findByExecutionIdOrderByIdAsc(e.getId()).stream()
                        .map(m -> new MeasurementHistory(m.getSpec().getName(), m.getMeasuredValue(),
                                m.getSpec().getUnit(), m.isInSpec(), m.getRecordedBy().getUsername(), m.getRecordedAt()))
                        .toList());
    }

    static UnitSummary summary(Unit u) {
        RoutingStep s = u.getCurrentStep();
        return new UnitSummary(u.getId(), u.getSerial(), u.getStatus(), u.getWorkOrder().getWoNumber(),
                u.getWorkOrder().getProduct().getPn(),
                s == null ? null : s.getSeq(), s == null ? null : s.getName(),
                s == null ? null : s.getStation().getId(), s == null ? null : s.getStation().getCode(),
                s == null ? null : s.getStation().getName(), u.getStepEnteredAt(), u.getUpdatedAt());
    }
}
