package com.traveler.mes.workorder;

import static com.traveler.mes.workorder.WorkOrderDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/work-orders")
@RequiredArgsConstructor
public class WorkOrderController {
    private final WorkOrderService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    WorkOrderView create(@Actor(Role.ENGINEER) User actor, @Valid @RequestBody CreateRequest req) {
        return service.create(req, actor);
    }

    @PostMapping("/{id}/release")
    WorkOrderView release(@Actor(Role.ENGINEER) User actor, @PathVariable Long id) {
        return service.release(id, actor);
    }

    @PutMapping("/{id}/quantity")
    WorkOrderView quantity(@Actor(Role.ENGINEER) User actor, @PathVariable Long id,
                           @Valid @RequestBody QuantityRequest req) {
        return service.changeQuantity(id, req, actor);
    }

    @PostMapping("/{id}/cancel")
    WorkOrderView cancel(@Actor(Role.ENGINEER) User actor, @PathVariable Long id, @Valid @RequestBody ReasonRequest req) {
        return service.cancel(id, req, actor);
    }

    @PostMapping("/{id}/close")
    WorkOrderView close(@Actor(Role.ENGINEER) User actor, @PathVariable Long id, @Valid @RequestBody ReasonRequest req) {
        return service.closeEarly(id, req, actor);
    }

    @GetMapping
    List<WorkOrderView> list(@Actor({Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.list();
    }

    @GetMapping("/{id}")
    WorkOrderView get(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }
}
