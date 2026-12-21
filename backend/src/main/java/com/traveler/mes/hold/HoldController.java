package com.traveler.mes.hold;

import static com.traveler.mes.hold.HoldDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class HoldController {
    private final HoldService service;

    @PostMapping("/units/{serial}/holds")
    @ResponseStatus(HttpStatus.CREATED)
    HoldView place(@Actor(Role.ENGINEER) User actor, @PathVariable String serial,
                   @Valid @RequestBody PlaceHoldRequest req) {
        return service.placeManual(serial, req, actor);
    }

    @GetMapping("/units/{serial}/holds")
    List<HoldView> forUnit(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable String serial) {
        return service.forUnit(serial);
    }

    @GetMapping("/holds")
    List<HoldView> active(@Actor({Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.active();
    }

    @PostMapping("/holds/{id}/release")
    HoldView release(@Actor(Role.ENGINEER) User actor, @PathVariable Long id,
                     @Valid @RequestBody ReleaseHoldRequest req) {
        return service.releaseManual(id, req, actor);
    }

    @PostMapping("/holds/{id}/override")
    HoldView override(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                      @Valid @RequestBody OverrideHoldRequest req) {
        return service.override(id, req, actor);
    }
}
