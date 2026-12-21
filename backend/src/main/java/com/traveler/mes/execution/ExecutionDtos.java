package com.traveler.mes.execution;

import com.traveler.mes.routing.LimitResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class ExecutionDtos {
    private ExecutionDtos() {}

    public record ScanRequest(@NotBlank String serial) {}

    public record ChecklistRequest(@NotNull Boolean checked) {}

    /** Either {@code barcode}, or {@code pn} + {@code lot} (+ {@code serial}). {@code qty} defaults to 1. */
    public record InstallPartRequest(@Size(max = 200) String barcode, @Size(max = 64) String pn,
                                     @Size(max = 64) String lot, @Size(max = 64) String serial,
                                     @Positive Integer qty) {}

    public record RemovePartRequest(@NotBlank @Size(max = 512) String reason) {}

    public record MeasurementRequest(@NotNull Long specId, @NotNull Double value) {}

    /** Everything a station tablet needs to show one step for one unit. */
    public record ExecutionView(Long executionId, int attempt, ExecutionStatus status, Instant startedAt,
                                UnitInfo unit, StepInfo step, List<ChecklistLine> checklist,
                                List<PartLine> parts, List<MeasurementLine> measurements,
                                boolean readyToComplete, List<String> missing) {}

    public record UnitInfo(String serial, String status, String workOrderNumber, String productPn) {}

    public record StepInfo(Long id, int seq, int totalSteps, String name, String instructions, boolean test,
                           Long stationId, String stationCode, String stationName) {}

    public record ChecklistLine(Long itemId, int seq, String text, boolean required, boolean checked,
                                String checkedBy, Instant checkedAt) {}

    public record PartLine(Long partNumberId, String pn, String description, int requiredQty, int installedQty,
                           List<InstallInfo> installs) {}

    public record InstallInfo(Long installId, String pn, String lot, String serial, int qty, String installedBy,
                              Instant installedAt, Instant removedAt, String removedBy, String removedReason) {}

    /** {@code min}/{@code max} are hard limits; {@code warnMin}/{@code warnMax} warning limits. */
    public record MeasurementLine(Long specId, String name, String unit, Double min, Double max, Double warnMin,
                                  Double warnMax, boolean required, Double value, LimitResult result, Boolean inSpec,
                                  boolean waived, String recordedBy, Instant recordedAt) {}

    /** FAIL (outside hard limits) opens {@code defectNumber} and puts the unit on hold. */
    public record MeasurementResult(Long specId, String name, double value, LimitResult result, boolean inSpec,
                                    Double min, Double max, Double warnMin, Double warnMax, String defectNumber,
                                    String message) {}

    public record CompleteResult(String serial, String unitStatus, Integer nextStepSeq, String nextStepName,
                                 String nextStationCode, String nextStationName, String message) {}
}
