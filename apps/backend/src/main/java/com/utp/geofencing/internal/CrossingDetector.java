package com.utp.geofencing.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.fleet.EntityUnarchived;
import com.utp.geofencing.CrossingRecorded;
import com.utp.organization.Tenant;
import com.utp.tracking.Position;
import com.utp.tracking.PositionBatchProcessor;
import com.utp.tracking.TrackingLocks;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** FR-005: an entity has crossed once two positions in a row are on the other side. */
@Component
class CrossingDetector implements PositionBatchProcessor {

    private static final float WORST_ACCURACY_METERS = 100;

    record State(UUID geofenceId, Boolean inside, Instant pendingSince, boolean insideNow) {
    }

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final TrackingLocks locks;

    CrossingDetector(JdbcClient jdbc, ApplicationEventPublisher events, TrackingLocks locks) {
        this.locks = locks;
        this.jdbc = jdbc;
        this.events = events;
    }

    /**
     * Its geofences keep watching it, starting from the next position newer than its latest. That can still be one that
     * its previous tracker recorded before the archive and sends only now.
     */
    @EventListener
    void on(EntityUnarchived event) {
        locks.entity(event.entityId());
        jdbc.sql("UPDATE geofence_entity SET inside = NULL, pending_since = NULL WHERE entity_id = ?").param(event.entityId()).update();
    }

    @Override
    public void process(UUID entityId, List<Position> positions) {
        for (var position : positions) {
            if (position.accuracyMeters() == null || position.accuracyMeters() <= WORST_ACCURACY_METERS) {
                evaluate(entityId, position);
            }
        }
    }

    private void evaluate(UUID entityId, Position position) {
        var states = jdbc.sql("""
                        SELECT ge.geofence_id, ge.inside, ge.pending_since, coalesce(ST_DWithin(g.center, p.location, g.radius_meters),
                               ST_Covers(g.area, p.location)) AS inside_now
                        FROM geofence_entity ge JOIN geofence g ON g.id = ge.geofence_id,
                             (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography AS location) p
                        WHERE ge.entity_id = ? AND g.active
                        ORDER BY ge.geofence_id FOR UPDATE OF ge
                        """)
                .params(position.longitude(), position.latitude(), entityId).query(State.class).list();
        for (var state : states) {
            if (state.inside() == null) {
                save(entityId, state.geofenceId(), state.insideNow(), null, position.recordedAt());
            } else if (state.inside() == state.insideNow()) {
                if (state.pendingSince() != null) {
                    save(entityId, state.geofenceId(), state.inside(), null, position.recordedAt());
                }
            } else if (state.pendingSince() == null) {
                save(entityId, state.geofenceId(), state.inside(), position.recordedAt(), position.recordedAt());
            } else {
                save(entityId, state.geofenceId(), state.insideNow(), null, position.recordedAt());
                record(entityId, state);
            }
        }
    }

    private void record(UUID entityId, State state) {
        var id = UUID.randomUUID();
        var recorded = jdbc.sql("""
                        INSERT INTO crossing (id, organization_id, geofence_id, entity_id, transition, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                        """)
                .params(id, Tenant.id(), state.geofenceId(), entityId,
                        state.insideNow() ? "ENTERED" : "EXITED", Timestamp.from(state.pendingSince()))
                .update() == 1;
        if (recorded) {
            events.publishEvent(new CrossingRecorded(Tenant.id(), id));
        }
    }

    private void save(UUID entityId, UUID geofenceId, boolean inside, Instant pendingSince, Instant evaluatedAt) {
        jdbc.sql("""
                        UPDATE geofence_entity SET inside = :inside, pending_since = :since, evaluated_at = :at
                        WHERE geofence_id = :geofence AND entity_id = :entity
                        """)
                .param("inside", inside).param("since", pendingSince == null ? null : Timestamp.from(pendingSince))
                .param("at", Timestamp.from(evaluatedAt)).param("geofence", geofenceId).param("entity", entityId).update();
    }
}
