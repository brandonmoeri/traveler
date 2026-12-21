package com.traveler.mes.dashboard;

import static com.traveler.mes.dashboard.DashboardDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
public class DashboardController {
    private final DashboardService service;

    @GetMapping("/line")
    LineDashboard line(@Actor({Role.ENGINEER, Role.ADMIN}) User actor,
                       @RequestParam(name = "line_id", defaultValue = "1") Long lineId) {
        return service.line(lineId);
    }
}
