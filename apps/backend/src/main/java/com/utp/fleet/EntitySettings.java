package com.utp.fleet;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What members have set for each vehicle or asset, and since when its present tracker is on it. */
@Component
@Transactional(readOnly = true)
public class EntitySettings {

    /**
     * @param offlineAfter null when the defaults apply
     * @param trackedSince when the present tracker was assigned
     */
    public record Tracked(UUID entityId, Duration offlineAfter, Instant trackedSince) {
    }

    private final JdbcClient jdbc;

    EntitySettings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Every entity that has a tracker at the given moment. */
    public List<Tracked> tracked(Instant now) {
        return jdbc.sql("""
                        SELECT e.id AS entity_id, e.offline_after_minutes, lower(a.valid_during) AS tracked_since
                        FROM tracked_entity e
                        JOIN source_assignment a ON a.entity_id = e.id AND a.valid_during @> CAST(? AS timestamptz)
                        """)
                .param(Timestamp.from(now))
                .query((row, number) -> {
                    var minutes = row.getObject("offline_after_minutes", Integer.class);
                    return new Tracked(row.getObject("entity_id", UUID.class),
                            minutes == null ? null : Duration.ofMinutes(minutes), row.getTimestamp("tracked_since").toInstant());
                }).list();
    }

    public String name(UUID entityId) {
        return jdbc.sql("SELECT name FROM tracked_entity WHERE id = ?").param(entityId).query(String.class).single();
    }

    public Optional<Float> speedLimitKmh(UUID entityId) {
        return jdbc.sql("SELECT speed_limit_kmh FROM tracked_entity WHERE id = ? AND speed_limit_kmh IS NOT NULL")
                .param(entityId).query(Float.class).optional();
    }
}
