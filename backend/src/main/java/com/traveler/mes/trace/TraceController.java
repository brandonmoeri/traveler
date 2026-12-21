package com.traveler.mes.trace;

import static com.traveler.mes.trace.TraceDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/trace")
@RequiredArgsConstructor
public class TraceController {
    private final TraceService service;

    @GetMapping
    TraceSearchResult search(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @RequestParam String pn,
                             @RequestParam String lot) {
        return service.search(pn, lot);
    }

    @PostMapping("/holds")
    @ResponseStatus(HttpStatus.CREATED)
    TraceActionView hold(@Actor(Role.ENGINEER) User actor, @Valid @RequestBody TraceHoldRequest req) {
        return service.hold(req, actor);
    }

    @GetMapping("/actions")
    List<TraceActionView> list(@Actor({Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.list();
    }

    @GetMapping("/actions/{id}")
    TraceActionView get(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping("/actions/{id}/units/{serial}/resolve")
    TraceActionView resolve(@Actor(Role.ENGINEER) User actor, @PathVariable Long id, @PathVariable String serial,
                            @Valid @RequestBody ResolveRequest req) {
        return service.resolve(id, serial, req, actor);
    }
}
