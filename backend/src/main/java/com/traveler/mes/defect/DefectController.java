package com.traveler.mes.defect;

import static com.traveler.mes.defect.DefectDtos.*;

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
public class DefectController {
    private final DefectService service;

    @PostMapping("/units/{serial}/defects")
    @ResponseStatus(HttpStatus.CREATED)
    DefectView flag(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable String serial,
                    @Valid @RequestBody FlagDefectRequest req) {
        return service.flag(serial, req, actor);
    }

    @GetMapping("/defects")
    List<DefectView> list(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                          @RequestParam(required = false) DefectStatus status) {
        return service.list(status);
    }

    @GetMapping("/defects/{id}")
    DefectDetail get(@Actor({Role.ENGINEER, Role.ADMIN}) User actor, @PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping("/defects/{id}/disposition")
    DefectView disposition(@Actor(Role.ENGINEER) User actor, @PathVariable Long id,
                           @Valid @RequestBody DispositionRequest req) {
        return service.disposition(id, req, actor);
    }

    @GetMapping("/units/{serial}/rework-review")
    List<ReworkReviewView> reviews(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor,
                                   @PathVariable String serial) {
        return service.reviews(serial);
    }

    @PostMapping("/rework-reviews/{id}")
    ReworkReviewView decide(@Actor({Role.TECHNICIAN, Role.ENGINEER}) User actor, @PathVariable Long id,
                            @Valid @RequestBody ReworkReviewRequest req) {
        return service.decideReview(id, req, actor);
    }
}
