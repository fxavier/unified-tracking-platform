package com.utp.geofencing;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Crossings {

    /**
     * @param alertWanted whether the geofence alerts in this direction
     * @param activeHours null when the geofence is always active
     */
    public record Crossing(UUID id, UUID geofenceId, UUID entityId, boolean entered, Instant occurredAt,
            boolean alertWanted, ActiveHours activeHours) {
    }

    private final JdbcClient jdbc;

    Crossings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Optional<Crossing> find(UUID id) {
        return jdbc.sql("""
                        SELECT c.id, c.geofence_id, c.entity_id, c.transition = 'ENTERED' AS entered, c.occurred_at,
                               CASE c.transition WHEN 'ENTERED' THEN g.alert_on_entry ELSE g.alert_on_exit END AS alert_wanted,
                               g.active_days, g.active_from, g.active_to
                        FROM crossing c JOIN geofence g ON g.id = c.geofence_id WHERE c.id = ?
                        """)
                .param(id)
                .query((row, number) -> new Crossing(row.getObject("id", UUID.class), row.getObject("geofence_id", UUID.class),
                        row.getObject("entity_id", UUID.class), row.getBoolean("entered"),
                        row.getTimestamp("occurred_at").toInstant(), row.getBoolean("alert_wanted"), activeHours(row)))
                .optional();
    }

    /**
     * Keeps the geofence from being deleted until the caller's transaction ends. Whoever stores a reference to it takes
     * this first: deleting locks the geofence and then what refers to it, so the other order could deadlock.
     *
     * @return false when it has been deleted
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdGeofence(UUID geofenceId) {
        return jdbc.sql("SELECT id FROM geofence WHERE id = ? FOR KEY SHARE").param(geofenceId).query(UUID.class).optional().isPresent();
    }

    @Transactional(readOnly = true)
    public String geofenceName(UUID geofenceId) {
        return jdbc.sql("SELECT name FROM geofence WHERE id = ?").param(geofenceId).query(String.class).single();
    }

    /** Reads the columns active_days, active_from and active_to. */
    public static ActiveHours activeHours(ResultSet row) throws SQLException {
        var days = row.getArray("active_days");
        return days == null ? null : new ActiveHours(
                Arrays.stream((Short[]) days.getArray()).map(day -> DayOfWeek.of(day)).collect(Collectors.toSet()),
                row.getObject("active_from", LocalTime.class), row.getObject("active_to", LocalTime.class));
    }
}
