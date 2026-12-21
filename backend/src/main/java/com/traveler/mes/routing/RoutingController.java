package com.traveler.mes.routing;

import static com.traveler.mes.routing.RoutingDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/routings")
@RequiredArgsConstructor
public class RoutingController {
    private final RoutingService service;

    @GetMapping
    List<RoutingView> list(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                           @RequestParam(name = "product_id", required = false) Long productId) {
        return service.list(productId);
    }

    @GetMapping("/{id}")
    RoutingView get(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RoutingView create(@Actor(Role.ADMIN) User actor, @Valid @RequestBody CreateRoutingRequest req) {
        return service.createDraft(req, actor);
    }

    @PutMapping("/{id}")
    RoutingView update(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                       @Valid @RequestBody UpdateRoutingRequest req) {
        return service.update(id, req, actor);
    }

    @PostMapping("/{id}/release")
    RoutingView release(@Actor(Role.ADMIN) User actor, @PathVariable Long id) {
        return service.release(id, actor);
    }

    @PostMapping("/{id}/new-version")
    @ResponseStatus(HttpStatus.CREATED)
    RoutingView newVersion(@Actor(Role.ADMIN) User actor, @PathVariable Long id) {
        return service.newVersion(id, actor);
    }
}
