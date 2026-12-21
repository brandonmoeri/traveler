package com.traveler.mes.execution;

import static com.traveler.mes.execution.ExecutionDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ExecutionController {
    private final ExecutionService service;

    @PostMapping("/stations/{stationId}/scan")
    ExecutionView scan(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long stationId,
                       @Valid @RequestBody ScanRequest req) {
        return service.scan(stationId, req.serial(), actor);
    }

    @GetMapping("/executions/{id}")
    ExecutionView get(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }

    @PutMapping("/executions/{id}/checklist/{itemId}")
    ExecutionView checklist(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id,
                            @PathVariable Long itemId, @Valid @RequestBody ChecklistRequest req) {
        return service.setChecklist(id, itemId, req.checked(), actor);
    }

    @PostMapping("/executions/{id}/parts")
    ExecutionView installPart(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id,
                              @Valid @RequestBody InstallPartRequest req) {
        return service.installPart(id, req, actor);
    }

    @PostMapping("/part-installs/{id}/remove")
    ExecutionView removePart(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id,
                             @Valid @RequestBody RemovePartRequest req) {
        return service.removePart(id, req.reason(), actor);
    }

    @PostMapping("/executions/{id}/measurements")
    MeasurementResult measurement(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id,
                                  @Valid @RequestBody MeasurementRequest req) {
        return service.recordMeasurement(id, req, actor);
    }

    @PostMapping("/executions/{id}/complete")
    CompleteResult complete(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id) {
        return service.complete(id, actor);
    }
}
