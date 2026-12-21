package com.traveler.mes.testing;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ApiKeyController {
    private final ApiKeyService service;

    public record IssueRequest(Boolean revokeExisting) {}

    /** Issues (rotates) a key. The response is the only time the key is shown. */
    @PostMapping("/stations/{id}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    ApiKeyService.IssuedKey issue(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                                  @RequestBody(required = false) IssueRequest req) {
        return service.issue(id, req == null || req.revokeExisting() == null || req.revokeExisting(), actor);
    }

    @GetMapping("/stations/{id}/api-keys")
    List<ApiKeyService.KeyView> list(@Actor(Role.ADMIN) User actor, @PathVariable Long id) {
        return service.list(id);
    }

    @PostMapping("/api-keys/{id}/revoke")
    ApiKeyService.KeyView revoke(@Actor(Role.ADMIN) User actor, @PathVariable Long id) {
        return service.revoke(id, actor);
    }
}
