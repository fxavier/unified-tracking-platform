package com.utp.fleet;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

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

    /** Finds by exact name or plate, for someone who may not look through the list. */
    public UUID find(String nameOrPlate) {
        var found = jdbc.sql("""
                        SELECT e.id FROM tracked_entity e LEFT JOIN vehicle_details v ON v.entity_id = e.id
                        WHERE lower(:text) IN (lower(e.name), lower(v.plate))
                        """)
                .param("text", nameOrPlate.strip()).query(UUID.class).list();
        if (found.size() != 1) {
            throw found.isEmpty() ? new ResponseStatusException(HttpStatus.NOT_FOUND, "No vehicle or asset has this name or plate")
                    : new ResponseStatusException(HttpStatus.CONFLICT, "Several have this name. Use the plate");
        }
        return found.getFirst();
    }

    public void requireExisting(UUID entityId) {
        if (jdbc.sql("SELECT id FROM tracked_entity WHERE id = ?").param(entityId).query(UUID.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    public String name(UUID entityId) {
        return jdbc.sql("SELECT name FROM tracked_entity WHERE id = ?").param(entityId).query(String.class).single();
    }

    public Optional<Float> speedLimitKmh(UUID entityId) {
        return jdbc.sql("SELECT speed_limit_kmh FROM tracked_entity WHERE id = ? AND speed_limit_kmh IS NOT NULL")
                .param(entityId).query(Float.class).optional();
    }
}
