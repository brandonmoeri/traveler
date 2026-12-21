package com.traveler.mes.unit;

import com.traveler.mes.execution.ExecutionDtos.InstallInfo;
import com.traveler.mes.execution.ExecutionStatus;
import com.traveler.mes.hold.HoldDtos.HoldView;
import java.time.Instant;
import java.util.List;

public final class UnitDtos {
    private UnitDtos() {}

    public record UnitSummary(Long id, String serial, UnitStatus status, String workOrderNumber, String productPn,
                              Integer stepSeq, String stepName, Long stationId, String stationCode,
                              String stationName, Instant stepEnteredAt, Instant updatedAt) {}

    /** One page of units; {@code nextCursor} is null on the last page. */
    public record UnitPage(List<UnitSummary> items, String nextCursor) {}

    /** The electronic traveler: everything that happened to one unit. */
    public record UnitTraveler(UnitSummary unit, int routingVersion, List<StepHistory> steps,
                               List<InstallInfo> parts, List<HoldView> holds) {}

    public record StepHistory(Long stepId, int seq, String name, String stationCode, boolean test, boolean current,
                              List<ExecutionHistory> executions) {}

    public record ExecutionHistory(Long executionId, int attempt, ExecutionStatus status, String operator,
                                   String stationCode, Instant startedAt, Instant completedAt,
                                   List<MeasurementHistory> measurements) {}

    public record MeasurementHistory(String name, double value, String unit, boolean inSpec, String recordedBy,
                                     Instant recordedAt) {}
}
