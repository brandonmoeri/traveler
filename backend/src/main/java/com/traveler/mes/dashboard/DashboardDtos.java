package com.traveler.mes.dashboard;

import java.time.Instant;
import java.util.List;

public final class DashboardDtos {
    private DashboardDtos() {}

    /** One payload for the engineer's line screen; also pushed over /ws/events as {@code type=dashboard}. */
    public record LineDashboard(Long lineId, Instant asOf, Instant dayStart, Totals totals,
                                List<StationWip> stations, List<Fpy> fpy) {}

    public record Totals(long wip, long waiting, long inWork, long onHold, long openDefects,
                         long completedToday, long scrappedToday) {}

    /**
     * {@code waiting}: at the station with no open execution; {@code inWork}: an execution is open;
     * {@code oldest*}: the longest a waiting or in-work unit has been at this step.
     * {@code bottleneck}: the station with the most units waiting or in work (ties: oldest unit).
     */
    public record StationWip(Long stationId, String code, String name, String kind, long waiting, long inWork,
                             long onHold, Instant oldestEnteredAt, Long oldestAgeSeconds, boolean bottleneck) {}

    /** First-pass yield: of the units whose first result at this test step arrived today, how many passed. */
    public record Fpy(Long stationId, String code, long firstResults, long firstPasses, Double fpyPercent) {}
}
