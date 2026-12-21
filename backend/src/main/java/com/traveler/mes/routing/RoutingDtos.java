package com.traveler.mes.routing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class RoutingDtos {
    private RoutingDtos() {}

    public record CreateRoutingRequest(@NotNull Long productId) {}

    /** Full replacement of a draft's steps; order in the list = step sequence. */
    public record UpdateRoutingRequest(@NotNull @Valid List<StepInput> steps, @Min(0) @Max(20) Integer maxReworkLoops) {}

    public record StepInput(@NotNull Long stationId,
                            @NotBlank @Size(max = 128) String name,
                            @Size(max = 4000) String instructions,
                            boolean test,
                            @Valid List<ChecklistInput> checklist,
                            @Valid List<PartReqInput> parts,
                            @Valid List<MeasurementInput> measurements) {}

    public record ChecklistInput(@NotBlank @Size(max = 512) String text, Boolean required) {}

    public record PartReqInput(@NotNull Long partNumberId, @Positive int qty) {}

    /** {@code min}/{@code max}: hard limits. {@code warnMin}/{@code warnMax}: optional warning limits inside them. */
    public record MeasurementInput(@NotBlank @Size(max = 128) String name, @Size(max = 32) String unit,
                                   Double min, Double max, Double warnMin, Double warnMax, Boolean required) {}

    public record RoutingView(Long id, Long productId, String productPn, int version, RoutingStatus status,
                              int maxReworkLoops, String createdBy, Instant createdAt, Instant releasedAt,
                              List<StepView> steps) {}

    public record StepView(Long id, int seq, Long stationId, String stationCode, String stationName, String name,
                           String instructions, boolean test, List<ChecklistView> checklist,
                           List<PartReqView> parts, List<MeasurementView> measurements) {}

    public record ChecklistView(Long id, int seq, String text, boolean required) {}

    public record PartReqView(Long id, Long partNumberId, String pn, String description, int qty) {}

    public record MeasurementView(Long id, String name, String unit, Double min, Double max, Double warnMin,
                                  Double warnMax, boolean required) {}

    public static RoutingView view(Routing r) {
        return new RoutingView(r.getId(), r.getProduct().getId(), r.getProduct().getPn(), r.getVersion(),
                r.getStatus(), r.getMaxReworkLoops(), r.getCreatedBy().getUsername(), r.getCreatedAt(), r.getReleasedAt(),
                r.getSteps().stream().map(RoutingDtos::view).toList());
    }

    public static StepView view(RoutingStep s) {
        return new StepView(s.getId(), s.getSeq(), s.getStation().getId(), s.getStation().getCode(),
                s.getStation().getName(), s.getName(), s.getInstructions(), s.isTest(),
                s.getChecklist().stream()
                        .map(c -> new ChecklistView(c.getId(), c.getSeq(), c.getText(), c.isRequired())).toList(),
                s.getPartReqs().stream()
                        .map(p -> new PartReqView(p.getId(), p.getPartNumber().getId(), p.getPartNumber().getPn(),
                                p.getPartNumber().getDescription(), p.getQty())).toList(),
                s.getMeasurementSpecs().stream()
                        .map(m -> new MeasurementView(m.getId(), m.getName(), m.getUnit(), m.getMinValue(),
                                m.getMaxValue(), m.getWarnMin(), m.getWarnMax(), m.isRequired())).toList());
    }
}
