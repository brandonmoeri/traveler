package com.traveler.mes.audit;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
public class AuditController {
    private final AuditService audit;

    @GetMapping
    List<AuditService.AuditView> list(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                                      @RequestParam("entity_type") String entityType,
                                      @RequestParam("entity_id") Long entityId) {
        return audit.history(entityType, entityId);
    }

    /** Recomputes the hash chain end to end. */
    @GetMapping("/verify")
    AuditService.ChainReport verify(@Actor({Role.ENGINEER, Role.ADMIN}) User actor) {
        return audit.verify();
    }
}
