package com.traveler.mes.dashboard;

import com.traveler.mes.live.LiveSocketHandler;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Pushes line totals on a timer (default every 2 s), never per event: a burst of 50 results/s costs
 * the same as a quiet line. Skipped when no client is connected.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DashboardPusher {
    private final DashboardService dashboard;
    private final LiveSocketHandler socket;

    @Value("${traveler.dashboard.push-enabled:true}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${traveler.dashboard.push-ms:2000}", initialDelay = 2000)
    void scheduled() {
        if (enabled) push();
    }

    public void push() {
        if (!socket.hasClients()) return;
        try {
            socket.broadcast(Map.of("type", "dashboard", "data", dashboard.line(1L)));
        } catch (RuntimeException e) {
            log.warn("Dashboard push failed", e);
        }
    }
}
