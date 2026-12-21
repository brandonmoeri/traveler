package com.traveler.mes.dashboard;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import static com.traveler.mes.dashboard.DashboardDtos.*;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Line totals computed in SQL, on the server. Sized for the design target (one line, ~12 stations,
 * ~1,000 units/day): every query is an indexed aggregate, cheap enough to run every couple of seconds.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    /** "Today" for completed counts and FPY starts at midnight in the plant's time zone. */
    @Value("${traveler.dashboard.zone:UTC}")
    private ZoneId zone;

    public LineDashboard line(Long lineId) {
        Instant now = Instant.now(clock);
        Instant dayStart = LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant();
        MapSqlParameterSource p = new MapSqlParameterSource("line", lineId)
                .addValue("since", Timestamp.from(dayStart));

        // waiting: at the station, nobody working it; in work: an execution is open; on hold: any hold
        Map<Long, long[]> counts = new HashMap<>();          // waiting, in work, on hold
        Map<Long, Instant> oldest = new HashMap<>();
        jdbc.query("""
                select station_id, state, count(*) as n, min(step_entered_at) as oldest
                from (select rs.station_id, u.step_entered_at,
                             case when u.status = 'ON_HOLD' then 'ON_HOLD'
                                  when exists (select 1 from step_executions e
                                               where e.unit_id = u.id and e.routing_step_id = u.current_step_id
                                                 and e.status = 'OPEN') then 'IN_WORK'
                                  else 'WAITING' end as state
                      from units u
                      join routing_steps rs on rs.id = u.current_step_id
                      join stations s on s.id = rs.station_id
                      where u.status in ('QUEUED', 'IN_PROCESS', 'ON_HOLD') and s.line_id = :line) w
                group by station_id, state
                """, p, rs -> {
            long station = rs.getLong("station_id");
            long[] c = counts.computeIfAbsent(station, k -> new long[3]);
            long n = rs.getLong("n");
            switch (rs.getString("state")) {
                case "WAITING" -> c[0] = n;
                case "IN_WORK" -> c[1] = n;
                default -> c[2] = n;
            }
            Timestamp t = rs.getTimestamp("oldest");
            if (t != null && !"ON_HOLD".equals(rs.getString("state"))) {
                oldest.merge(station, t.toInstant(), (a, b) -> a.isBefore(b) ? a : b);
            }
        });

        List<StationRow> stationRows = jdbc.query("""
                select id, code, name, kind from stations where active = true and line_id = :line order by code
                """, p, (rs, i) -> new StationRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                rs.getString("kind")));

        Long bottleneck = stationRows.stream()
                .filter(s -> working(counts.get(s.id())) > 0)
                .max(Comparator.<StationRow>comparingLong(s -> working(counts.get(s.id())))
                        .thenComparing(s -> oldest.getOrDefault(s.id(), now), Comparator.reverseOrder()))
                .map(s -> s.id()).orElse(null);

        List<StationWip> stations = stationRows.stream().map(s -> {
            long[] c = counts.getOrDefault(s.id(), new long[3]);
            Instant o = oldest.get(s.id());
            return new StationWip(s.id(), s.code(), s.name(), s.kind(), c[0], c[1], c[2], o,
                    o == null ? null : Duration.between(o, now).toSeconds(), s.id().equals(bottleneck));
        }).toList();

        long waiting = stations.stream().mapToLong(s -> s.waiting()).sum();
        long inWork = stations.stream().mapToLong(s -> s.inWork()).sum();
        long onHold = stations.stream().mapToLong(s -> s.onHold()).sum();
        Long openDefects = jdbc.queryForObject(
                "select count(*) from defects where status = 'OPEN'", p, Long.class);
        Map<String, Long> doneToday = new HashMap<>();
        jdbc.query("""
                select u.status, count(*) as n from units u join work_orders w on w.id = u.work_order_id
                where u.completed_at >= :since and u.status in ('COMPLETE', 'SCRAPPED') and w.line_id = :line
                group by u.status
                """, p, rs -> { doneToday.put(rs.getString("status"), rs.getLong("n")); });

        List<Fpy> fpy = jdbc.query("""
                select s.id, s.code, count(*) as firsts,
                       sum(case when tr.result = 'PASS' then 1 else 0 end) as passes
                from test_results tr
                join stations s on s.id = tr.station_id
                where tr.received_at >= :since and s.line_id = :line
                  and tr.id = (select min(t2.id) from test_results t2
                               where t2.unit_id = tr.unit_id and t2.routing_step_id = tr.routing_step_id
                                 and t2.outcome <> 'REJECTED')
                group by s.id, s.code
                order by s.code
                """, p, (rs, i) -> {
            long firsts = rs.getLong("firsts");
            long passes = rs.getLong("passes");
            return new Fpy(rs.getLong("id"), rs.getString("code"), firsts, passes,
                    firsts == 0 ? null : Math.round(passes * 1000.0 / firsts) / 10.0);
        });

        return new LineDashboard(lineId, now, dayStart,
                new Totals(waiting + inWork + onHold, waiting, inWork, onHold,
                        openDefects == null ? 0 : openDefects,
                        doneToday.getOrDefault("COMPLETE", 0L), doneToday.getOrDefault("SCRAPPED", 0L)),
                stations, fpy);
    }

    private static long working(long[] c) {
        return c == null ? 0 : c[0] + c[1];
    }

    private record StationRow(Long id, String code, String name, String kind) {}
}
