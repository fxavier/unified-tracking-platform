package com.utp.tracking.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Purpose;
import com.utp.fleet.EntityAccess;
import com.utp.organization.CurrentMember;
import com.utp.tracking.HistoryRequests;
import com.utp.tracking.Position;
import com.utp.tracking.PositionHistory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tracking")
class TrackingController {

    /** @param lastReportedAt when the tracker last reported, which it may have done since without knowing where it was */
    record LatestPosition(UUID entityId, Instant recordedAt, Instant lastReportedAt, double latitude, double longitude, Float accuracyMeters,
            Float speedKmh, Float heading, Integer batteryPercentage, Boolean ignition) {
    }

    /** @param now the server's time, so that a wrong clock on the viewer's side cannot make old positions look new */
    record Latest(Instant now, List<LatestPosition> positions) {
    }

    record QuarantineSummary(UUID sourceId, String reason, long count, Instant lastReceivedAt) {
    }

    private final HistoryRequests requests;
    private final PositionHistory history;
    private final JdbcClient jdbc;
    private final EntityAccess access;
    private final Clock clock;

    TrackingController(HistoryRequests requests, PositionHistory history, JdbcClient jdbc, EntityAccess access, Clock clock) {
        this.requests = requests;
        this.history = history;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    // ponytail: always returns every visible entity, not only the changed ones. Add a "since" parameter when an
    // organization has hundreds of entities.
    @GetMapping("/latest")
    @PreAuthorize("hasAuthority('tracking:read')")
    @Transactional(readOnly = true)
    public Latest latest() {
        return new Latest(clock.instant(), jdbc.sql("""
                        SELECT entity_id, recorded_at, last_received_at AS last_reported_at, ST_Y(location::geometry) AS latitude, ST_X(location::geometry) AS longitude,
                               accuracy_meters, speed_kmh, heading, battery_percentage, ignition
                        FROM latest_position WHERE entity_id = ANY(?)
                        """)
                .param(access.visible().toArray(UUID[]::new))
                // By hand, like PositionHistory: every open map asks for this every 5 seconds.
                .query((row, number) -> new LatestPosition(row.getObject("entity_id", UUID.class),
                        row.getTimestamp("recorded_at").toInstant(), row.getTimestamp("last_reported_at").toInstant(),
                        row.getDouble("latitude"), row.getDouble("longitude"), row.getObject("accuracy_meters", Float.class),
                        row.getObject("speed_kmh", Float.class), row.getObject("heading", Float.class),
                        row.getObject("battery_percentage", Integer.class), row.getObject("ignition", Boolean.class))).list());
    }

    @GetMapping("/entities/{id}/history")
    @PreAuthorize("hasAuthority('tracking:read_history')")
    List<Position> history(@PathVariable UUID id, @RequestParam Instant from, @RequestParam Instant to,
            @RequestParam Purpose purpose) {
        requests.authorize("HISTORY_VIEWED", id, from, to, purpose, HistoryRequests.LONGEST_HISTORY);
        return history.between(id, from, to);
    }

    @GetMapping("/quarantine")
    @PreAuthorize("hasAuthority('fleet:manage')")
    @Transactional(readOnly = true)
    public List<QuarantineSummary> quarantine() {
        // A quarantined position may not belong to any entity, so only members with full access see the summary.
        return !CurrentMember.get().allEntities() ? List.of() : jdbc.sql("""
                        SELECT source_id, reason, count(*) AS count, max(received_at) AS last_received_at
                        FROM position_quarantine GROUP BY source_id, reason ORDER BY last_received_at DESC
                        """)
                .query(QuarantineSummary.class).list();
    }
}
