package com.traveler.mes.defect;

import com.traveler.mes.hold.HoldDtos.HoldView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class DefectDtos {
    private DefectDtos() {}

    /** Technician flag. {@code category}: Damaged part, Out of spec, Missing part, Other… */
    public record FlagDefectRequest(@Size(max = 64) String category, @NotBlank @Size(max = 2000) String description) {}

    public record DispositionRequest(@NotNull DispositionDecision decision, Long reworkToStepId,
                                     @NotBlank @Size(max = 2000) String notes) {}

    public record ReworkReviewRequest(@NotNull ReworkDecision decision, @Size(max = 512) String reason) {}

    public record DefectView(Long id, String defectNumber, String serial, String unitStatus, DefectSource source,
                             String category, String description, Integer stepSeq, String stepName,
                             String stationCode, Long testResultId, Long measurementId, DefectStatus status,
                             String openedBy, Instant openedAt, Instant closedAt, String closedNote,
                             DispositionView disposition) {}

    public record DispositionView(DispositionDecision decision, Integer reworkToStepSeq, String reworkToStepName,
                                  String notes, String decidedBy, Instant decidedAt) {}

    /** Ticket detail for the engineer's disposition screen. */
    public record DefectDetail(DefectView defect, int reworkCount, int maxReworkLoops, boolean reworkAllowed,
                               List<StepOption> reworkTargets, List<HoldView> activeHolds) {}

    public record StepOption(Long stepId, int seq, String name, String stationCode) {}

    public record ReworkReviewView(Long id, String defectNumber, Long partInstallId, String pn, String lot,
                                   String partSerial, int qty, int installedAtStepSeq, ReworkDecision decision,
                                   String reason, String decidedBy, Instant decidedAt) {}
}
