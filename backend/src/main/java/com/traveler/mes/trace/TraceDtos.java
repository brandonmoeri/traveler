package com.traveler.mes.trace;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class TraceDtos {
    private TraceDtos() {}

    /**
     * {@code serials}: the units the engineer ticked (held unless scrapped). Omitted: every unit that still
     * contains the lot, skipping complete units unless {@code includeComplete}.
     */
    public record TraceHoldRequest(@NotBlank String pn, @NotBlank String lot, @NotBlank @Size(max = 400) String reason,
                                   List<String> serials, Boolean includeComplete) {}

    public record ResolveRequest(@NotNull TraceOutcome outcome, @NotBlank @Size(max = 400) String notes) {}

    public record TraceSearchResult(String pn, String description, String lot, int unitCount, List<TraceUnitRow> units) {}

    /** {@code containsNow}: false when every piece from the lot was later removed from the unit. */
    public record TraceUnitRow(String serial, String status, String workOrderNumber, Integer stepSeq, String stepName,
                               String stationCode, int activeQty, int removedQty, boolean containsNow,
                               Instant firstInstalledAt, boolean onTraceHold) {}

    public record TraceActionView(Long id, String traceNumber, String pn, String lot, String reason, String status,
                                  int unitCount, String createdBy, Instant createdAt, List<TraceActionUnitView> units) {}

    public record TraceActionUnitView(String serial, String unitStatus, TraceOutcome outcome, Long holdId,
                                      boolean holdActive, String notes, String defectNumber, String decidedBy,
                                      Instant decidedAt) {}
}
