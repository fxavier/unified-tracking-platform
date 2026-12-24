package com.utp.tracking;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Where an entity has been. The caller checks access and records the purpose. */
@Component
public class PositionHistory {

    private final JdbcClient jdbc;

    PositionHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return positions from {@code from} up to but not including {@code to}, oldest first */
    @Transactional(readOnly = true)
    public List<Position> between(UUID entityId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT entity_id, recorded_at, ST_Y(location::geometry) AS latitude, ST_X(location::geometry) AS longitude,
                               accuracy_meters, speed_kmh, heading, battery_percentage, ignition, odometer_meters
                        FROM position WHERE entity_id = ? AND recorded_at >= ? AND recorded_at < ? ORDER BY recorded_at
                        """)
                .params(entityId, Timestamp.from(from), Timestamp.from(to)).query(Position.class).list();
    }
}
