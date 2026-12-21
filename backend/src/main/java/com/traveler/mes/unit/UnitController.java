package com.traveler.mes.unit;

import static com.traveler.mes.unit.UnitDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class UnitController {
    private final UnitService service;
    private final UnitLabelService labels;

    @GetMapping("/units")
    UnitPage search(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                             @RequestParam(required = false) UnitStatus status,
                             @RequestParam(name = "station_id", required = false) Long stationId,
                             @RequestParam(name = "work_order_id", required = false) Long workOrderId,
                             @RequestParam(required = false) String q,
                             @RequestParam(required = false) String cursor,
                             @RequestParam(required = false) Integer limit) {
        return service.search(status, stationId, workOrderId, q, cursor, limit);
    }

    @GetMapping("/units/{serial}")
    UnitTraveler traveler(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor,
                          @PathVariable String serial) {
        return service.traveler(serial);
    }

    /** Printable unit label: DataMatrix of the serial only, with product, revision and date code as text. */
    @GetMapping(value = "/units/{serial}/label.svg", produces = "image/svg+xml")
    ResponseEntity<String> label(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor,
                                 @PathVariable String serial) {
        return ResponseEntity.ok().contentType(MediaType.valueOf("image/svg+xml"))
                .header("Cache-Control", "private, max-age=3600")
                .body(labels.svg(serial));
    }

    @GetMapping("/stations/{stationId}/queue")
    List<UnitSummary> queue(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor,
                            @PathVariable Long stationId) {
        return service.queue(stationId);
    }
}
