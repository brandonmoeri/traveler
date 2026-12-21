package com.traveler.mes.hold;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class HoldDtos {
    private HoldDtos() {}

    public record PlaceHoldRequest(@NotBlank @Size(max = 512) String reason) {}

    public record ReleaseHoldRequest(@NotBlank @Size(max = 512) String notes) {}

    public record OverrideHoldRequest(@NotBlank @Size(max = 480) String reason) {}

    public record HoldView(Long id, String serial, HoldSource source, Long defectId, Long traceActionId,
                           String reason, String placedBy, Instant placedAt, String releasedBy,
                           Instant releasedAt, String releaseNotes, boolean active, String unitStatus) {
        public static HoldView of(Hold h) {
            return new HoldView(h.getId(), h.getUnit().getSerial(), h.getSource(), h.getDefectId(),
                    h.getTraceActionId(), h.getReason(),
                    h.getPlacedBy() == null ? "system" : h.getPlacedBy().getUsername(), h.getPlacedAt(),
                    h.getReleasedBy() == null ? null : h.getReleasedBy().getUsername(), h.getReleasedAt(),
                    h.getReleaseNotes(), h.isActive(), h.getUnit().getStatus().name());
        }
    }
}
