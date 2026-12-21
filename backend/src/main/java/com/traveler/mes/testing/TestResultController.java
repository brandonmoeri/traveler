package com.traveler.mes.testing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TestResultController {
    private final TestResultIngestService ingest;
    private final TestResultPublisher publisher;
    private final ObjectMapper json;

    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record IngestResponse(String eventId, String status) {}

    public record TestResultView(Long id, String eventId, String stationCode, Integer stepSeq, String procedure,
                                 int attempt, String result, TestResultOutcome outcome, String rejectReason,
                                 String equipmentId, String equipmentFirmware, Instant completedAt, Instant receivedAt) {}

    /**
     * Test-station ingest, authenticated by the station's own key (X-Api-Key), not a user.
     * Validates synchronously, then publishes; 202 means the result is durably queued.
     */
    @PostMapping("/test-results")
    ResponseEntity<IngestResponse> ingest(@RequestHeader(value = "X-Api-Key", required = false) String apiKey,
                                          @Valid @RequestBody TestResultEvent event) {
        if (ingest.validate(apiKey, event)) {
            return ResponseEntity.ok(new IngestResponse(event.eventId(), "DUPLICATE"));
        }
        publisher.publish(event, toJson(event)); // outside any transaction
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new IngestResponse(event.eventId(), "ACCEPTED"));
    }

    @GetMapping("/units/{serial}/test-results")
    List<TestResultView> forUnit(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable String serial) {
        return ingest.forUnit(serial);
    }

    private String toJson(TestResultEvent e) {
        try {
            return json.writeValueAsString(e);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
