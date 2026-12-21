package com.traveler.mes.reference;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ReferenceDtos {
    private ReferenceDtos() {}

    public record StationRequest(@NotBlank @Size(max = 32) String code,
                                 @NotBlank @Size(max = 128) String name,
                                 @NotNull StationKind kind,
                                 Boolean active,
                                 @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(5) Integer autoRetests) {}

    public record StationView(Long id, String code, String name, StationKind kind, boolean active, Integer autoRetests) {
        static StationView of(Station s) {
            return new StationView(s.getId(), s.getCode(), s.getName(), s.getKind(), s.isActive(), s.getAutoRetests());
        }
    }

    public record PartNumberRequest(@NotBlank @Size(max = 64) @Pattern(regexp = "[^|]+", message = "must not contain '|'") String pn,
                                    @NotBlank @Size(max = 256) String description,
                                    @NotNull PartTracking tracking,
                                    Boolean active) {}

    public record PartNumberView(Long id, String pn, String description, PartTracking tracking, boolean active) {
        static PartNumberView of(PartNumber p) {
            return new PartNumberView(p.getId(), p.getPn(), p.getDescription(), p.getTracking(), p.isActive());
        }
    }

    public record ProductRequest(@NotBlank @Size(max = 64) String pn,
                                 @NotBlank @Size(max = 128) String name,
                                 @NotBlank @Pattern(regexp = "[A-Z0-9]{2,8}", message = "2-8 uppercase letters or digits")
                                 String serialPrefix,
                                 @Pattern(regexp = "[A-Z0-9]{1,8}", message = "1-8 uppercase letters or digits")
                                 String revision) {}

    public record ProductView(Long id, String pn, String name, String serialPrefix, String revision) {
        static ProductView of(Product p) {
            return new ProductView(p.getId(), p.getPn(), p.getName(), p.getSerialPrefix(), p.getRevision());
        }
    }
}
