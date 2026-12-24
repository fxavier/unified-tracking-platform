package com.utp.tracking.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.EntityDataHolder;
import com.utp.audit.Erasure;
import com.utp.fleet.EntityInUse;
import com.utp.tracking.TrackingLocks;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Runs before the other holders, because its locks keep new positions out until the erasure is recorded. */
@Component
@Order(0)
class TrackingData implements EntityDataHolder, EntityInUse {

    private final JdbcClient jdbc;
    private final TrackingLocks locks;

    TrackingData(JdbcClient jdbc, TrackingLocks locks) {
        this.jdbc = jdbc;
        this.locks = locks;
    }

    @Override
    public void erase(Erasure erasure) {
        erasure.sources().stream().map(Erasure.SourcePeriod::externalId).distinct().sorted().forEach(locks::source);
        locks.entity(erasure.entityId());
        var from = Timestamp.from(erasure.from());
        var to = Timestamp.from(erasure.to());
        // ponytail: one statement, a second or two for a year of positions. In batches, as §6 suggests, if it gets slow.
        jdbc.sql("DELETE FROM position WHERE entity_id = ? AND recorded_at >= ? AND recorded_at < ?")
                .params(erasure.entityId(), from, to).update();
        jdbc.sql("DELETE FROM latest_position WHERE entity_id = ? AND recorded_at >= ? AND recorded_at < ?")
                .params(erasure.entityId(), from, to).update();
        jdbc.sql("""
                        DELETE FROM entity_condition WHERE entity_id = :entity
                            AND (started_at >= :from AND started_at < :to OR pending_since >= :from AND pending_since < :to)
                        """)
                .param("entity", erasure.entityId()).param("from", from).param("to", to).update();
        for (var source : erasure.sources()) {
            // A tracker with a wrong clock is judged by when its position arrived.
            jdbc.sql("""
                            DELETE FROM position_quarantine WHERE source_id = :source
                                AND CASE WHEN reason IN ('IN_THE_FUTURE', 'TOO_OLD') THEN received_at ELSE recorded_at END >= :from
                                AND CASE WHEN reason IN ('IN_THE_FUTURE', 'TOO_OLD') THEN received_at ELSE recorded_at END < :to
                            """)
                    .param("source", source.sourceId()).param("from", Timestamp.from(source.from()))
                    .param("to", Timestamp.from(source.to())).update();
        }
    }

    @Override
    public boolean hasData(UUID entityId) {
        // A position being stored right now counts as well.
        locks.entity(entityId);
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM position WHERE entity_id = ?)").param(entityId).query(Boolean.class).single();
    }

    // ponytail: sorts all that these trackers reported in the period, seconds for a year. Look only outside the assignments if it gets slow.
    @Override
    public List<StoredPeriod> storedPeriods(UUID entityId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT source_id, min(recorded_at) AS "from", least(max(recorded_at) + interval '1 millisecond', :to) AS "to"
                        FROM (SELECT source_id, entity_id, recorded_at,
                                     row_number() OVER (PARTITION BY source_id ORDER BY recorded_at, event_id)
                                     - row_number() OVER (PARTITION BY source_id, entity_id ORDER BY recorded_at, event_id) AS stretch
                              FROM position
                              WHERE recorded_at >= :from AND recorded_at < :to AND source_id IN (
                                  SELECT source_id FROM position WHERE entity_id = :entity AND recorded_at >= :from AND recorded_at < :to)) p
                        WHERE entity_id = :entity GROUP BY source_id, stretch
                        """)
                .param("entity", entityId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query(StoredPeriod.class).list();
    }
}
