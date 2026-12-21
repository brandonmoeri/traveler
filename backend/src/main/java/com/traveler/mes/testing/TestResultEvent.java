package com.traveler.mes.testing;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

/**
 * Test-station result event, schema version 1 (camelCase on the wire, unlike the rest of the API).
 * {@code eventId} makes redelivery harmless; {@code attempt} drives the retest rule.
 * The stored JSON must fit {@code test_results.payload}; larger results are refused with 413 before queuing.
 */
@JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
public record TestResultEvent(
        @NotNull Integer schemaVersion,
        @NotBlank @Size(max = 64) String eventId,
        @NotBlank @Size(max = 32) String stationId,
        @NotBlank @Size(max = 32) String unitSerial,
        @Valid Procedure procedure,
        @NotNull @Min(1) Integer attempt,
        Instant startedAt,
        Instant completedAt,
        @NotNull Verdict result,
        @Valid @Size(max = MAX_MEASUREMENTS) List<MeasurementEntry> measurements,
        @Valid Equipment equipment) {

    /** Size of {@code test_results.payload} (varchar, so characters). */
    public static final int MAX_PAYLOAD_CHARS = 16000;
    public static final int MAX_MEASUREMENTS = 200;

    public enum Verdict { PASS, FAIL }

    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record Procedure(@Size(max = 128) String name, @Size(max = 32) String revision) {}

    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record MeasurementEntry(@NotBlank @Size(max = 128) String name, Double value, @Size(max = 32) String unit,
                                   Double low, Double high, Boolean pass) {}

    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record Equipment(@Size(max = 64) String id, @Size(max = 64) String firmware) {}
}
