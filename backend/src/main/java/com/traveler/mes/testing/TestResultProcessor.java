package com.traveler.mes.testing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.traveler.mes.audit.AuditService;
import com.traveler.mes.defect.Defect;
import com.traveler.mes.defect.DefectService;
import com.traveler.mes.defect.DefectSource;
import com.traveler.mes.execution.ExecutionStatus;
import com.traveler.mes.execution.StepExecution;
import com.traveler.mes.execution.StepExecutionRepository;
import com.traveler.mes.execution.StepProgression;
import com.traveler.mes.reference.Station;
import com.traveler.mes.reference.StationRepository;
import com.traveler.mes.routing.RoutingStep;
import com.traveler.mes.unit.Unit;
import com.traveler.mes.unit.UnitRepository;
import com.traveler.mes.unit.UnitService;
import com.traveler.mes.unit.UnitStatus;
import com.traveler.mes.workorder.WorkOrderService;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies one accepted test result (Workflow 2). Idempotent on {@code eventId}.
 * <ul>
 *   <li>PASS: the test step completes and the unit moves on.</li>
 *   <li>FAIL within the station's automatic retests: stored; the unit stays for a retest.</li>
 *   <li>FAIL beyond them: the step fails, a defect opens and the unit goes on hold, in one transaction.</li>
 * </ul>
 * The retest count is the larger of the payload's {@code attempt} and the fails already recorded on this
 * visit, so a station resending {@code attempt: 1} cannot hide repeated failures.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TestResultProcessor {
    private final TestResultRepository results;
    private final StationRepository stations;
    private final UnitRepository unitRepo;
    private final UnitService units;
    private final StepExecutionRepository executions;
    private final StepProgression progression;
    private final DefectService defects;
    private final WorkOrderService workOrders;
    private final TestingProperties props;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;

    @Transactional
    public void process(String payload) {
        TestResultEvent e = parse(payload);
        if (results.existsByEventId(e.eventId())) {
            log.info("Duplicate test result {} ignored", e.eventId());
            return;
        }
        Instant now = Instant.now(clock);
        Station station = stations.findByCode(e.stationId())
                .orElseThrow(() -> new IllegalStateException("Unknown station " + e.stationId()));

        TestResult r = new TestResult();
        r.setEventId(e.eventId());
        r.setStation(station);
        r.setSchemaVersion(e.schemaVersion());
        r.setAttempt(e.attempt());
        r.setResult(e.result());
        r.setProcedureName(e.procedure() == null ? null : e.procedure().name());
        r.setProcedureRevision(e.procedure() == null ? null : e.procedure().revision());
        r.setEquipmentId(e.equipment() == null ? null : e.equipment().id());
        r.setEquipmentFirmware(e.equipment() == null ? null : e.equipment().firmware());
        r.setStartedAt(e.startedAt());
        r.setCompletedAt(e.completedAt());
        r.setReceivedAt(now);
        r.setPayload(payload);

        Unit unit = unitRepo.findBySerial(e.unitSerial()).orElse(null);
        r.setUnit(unit);
        String reject = rejectReason(unit, station);
        if (reject != null) { // state changed between ingest and processing
            r.setOutcome(TestResultOutcome.REJECTED);
            r.setRejectReason(reject);
            results.save(r);
            audit.record(null, "test_result", r.getId(), "rejected", Map.of("event_id", e.eventId(), "reason", reject));
            return;
        }

        RoutingStep step = unit.getCurrentStep();
        StepExecution ex = openExecution(unit, step, station, now);
        r.setRoutingStep(step);
        r.setExecution(ex);

        if (e.result() == TestResultEvent.Verdict.PASS) {
            r.setOutcome(TestResultOutcome.PASSED);
            results.save(r);
            ex.setStatus(ExecutionStatus.COMPLETE);
            ex.setCompletedAt(now);
            record(r, unit, e);
            progression.advance(unit, step, null, now);
            return;
        }

        int allowed = station.getAutoRetests() != null ? station.getAutoRetests() : props.autoRetests();
        long priorFails = results.countByExecutionIdAndResult(ex.getId(), TestResultEvent.Verdict.FAIL);
        long failNumber = Math.max(e.attempt(), priorFails + 1);
        if (failNumber <= allowed) {
            r.setOutcome(TestResultOutcome.RETEST_ALLOWED);
            results.save(r);
            units.touch(unit, now);
            record(r, unit, e);
            return;
        }
        r.setOutcome(TestResultOutcome.DEFECT_OPENED);
        results.save(r);
        ex.setStatus(ExecutionStatus.FAILED);
        ex.setCompletedAt(now);
        record(r, unit, e);
        Defect d = defects.open(unit, DefectSource.TEST_FAIL, "Test failure", describe(e, station, failNumber),
                ex, r.getId(), null, null);
        log.info("Test result {} failed {} at {}; opened {}", e.eventId(), unit.getSerial(), station.getCode(),
                d.getDefectNumber());
    }

    /** Null when the unit can take a result from this station now. */
    static String rejectReason(Unit unit, Station station) {
        if (unit == null) return "Unknown unit";
        if (unit.getStatus() != UnitStatus.QUEUED && unit.getStatus() != UnitStatus.IN_PROCESS) {
            return "Unit is " + unit.getStatus();
        }
        RoutingStep step = unit.getCurrentStep();
        if (step == null || !step.getStation().getId().equals(station.getId())) {
            return "Unit is not at " + station.getCode() + (step == null ? "" : " (it is at " + step.getStation().getCode() + ")");
        }
        if (!step.isTest()) return "Step " + step.getSeq() + " at " + station.getCode() + " is not a test step";
        return null;
    }

    private StepExecution openExecution(Unit unit, RoutingStep step, Station station, Instant now) {
        return executions.findFirstByUnitIdAndRoutingStepIdAndStatus(unit.getId(), step.getId(), ExecutionStatus.OPEN)
                .orElseGet(() -> {
                    StepExecution ex = new StepExecution();
                    ex.setUnit(unit);
                    ex.setRoutingStep(step);
                    ex.setStation(station);
                    ex.setAttempt((int) executions.countByUnitIdAndRoutingStepId(unit.getId(), step.getId()) + 1);
                    ex.setStatus(ExecutionStatus.OPEN);
                    ex.setStartedAt(now);
                    executions.save(ex);
                    audit.record(null, "execution", ex.getId(), "started",
                            Map.of("unit", unit.getSerial(), "step_seq", step.getSeq(), "station", station.getCode()));
                    if (unit.getStatus() == UnitStatus.QUEUED) {
                        unit.setStatus(UnitStatus.IN_PROCESS);
                        audit.record(null, "unit", unit.getId(), "status_changed",
                                Map.of("from", UnitStatus.QUEUED, "to", UnitStatus.IN_PROCESS));
                        workOrders.onUnitProgress(unit.getWorkOrder(), null);
                    }
                    return ex;
                });
    }

    private void record(TestResult r, Unit unit, TestResultEvent e) {
        Map<String, Object> data = new HashMap<>();
        data.put("event_id", e.eventId());
        data.put("unit", unit.getSerial());
        data.put("result", e.result());
        data.put("attempt", e.attempt());
        data.put("outcome", r.getOutcome());
        if (r.getProcedureName() != null) data.put("procedure", r.getProcedureName() + " rev " + r.getProcedureRevision());
        audit.record(null, "test_result", r.getId(), "processed", data);
    }

    private static String describe(TestResultEvent e, Station station, long failNumber) {
        String proc = e.procedure() == null || e.procedure().name() == null ? "Test"
                : e.procedure().name() + (e.procedure().revision() == null ? "" : " rev " + e.procedure().revision());
        List<TestResultEvent.MeasurementEntry> failed = e.measurements() == null ? List.of()
                : e.measurements().stream().filter(m -> Boolean.FALSE.equals(m.pass())).toList();
        String detail = failed.isEmpty() ? "" : ": " + failed.stream().map(m -> m.name() + " " + m.value()
                + (m.unit() == null ? "" : " " + m.unit()) + " (limits " + m.low() + "–" + m.high() + ")")
                .collect(Collectors.joining("; "));
        return proc + " failed at " + station.getCode() + " (fail " + failNumber + ")" + detail;
    }

    private TestResultEvent parse(String payload) {
        try {
            return json.readValue(payload, TestResultEvent.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Unreadable test result payload", ex);
        }
    }
}
