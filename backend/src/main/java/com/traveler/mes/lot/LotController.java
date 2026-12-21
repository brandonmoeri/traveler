package com.traveler.mes.lot;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/lots")
@RequiredArgsConstructor
public class LotController {
    private final LotService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LotService.LotView create(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                              @Valid @RequestBody LotService.CreateLotRequest req) {
        return service.create(req, actor);
    }

    @GetMapping
    List<LotService.LotView> list(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor,
                                  @RequestParam(required = false) String pn) {
        return service.list(pn);
    }

    @GetMapping("/{id}")
    LotService.LotView get(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping("/{id}/quarantine")
    LotService.QuarantineResult quarantine(@Actor(Role.ENGINEER) User actor, @PathVariable Long id,
                                           @Valid @RequestBody LotService.QuarantineRequest req) {
        return service.quarantine(id, req, actor);
    }

    @PostMapping("/{id}/release")
    LotService.LotView release(@Actor(Role.ENGINEER) User actor, @PathVariable Long id,
                               @Valid @RequestBody LotService.ReleaseRequest req) {
        return service.release(id, req, actor);
    }
}
