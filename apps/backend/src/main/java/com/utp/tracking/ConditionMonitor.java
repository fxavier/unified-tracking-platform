package com.utp.tracking;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.utp.fleet.EntitySettings;
import com.utp.fleet.EntityUnarchived;
import com.utp.organization.Organizations;
import com.utp.organization.Suspensions;
import com.utp.organization.Tenant;
import com.utp.tracking.ConditionChanged.Type;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Notices when a condition of an entity starts and ends. */
@Component
class ConditionMonitor implements PositionBatchProcessor {

    private static final Duration OFFLINE_WITH_IGNITION = Duration.ofHours(2);
    // Parked trackers sleep.
    private static final Duration OFFLINE_OTHERWISE = Duration.ofHours(24);

    // Apart, so that a battery hovering around one level does not raise one alert after another.
    private static final int LOW_BATTERY_PERCENTAGE = 20;
    private static final int RECOVERED_BATTERY_PERCENTAGE = 30;

    private record State(UUID id, Instant pendingSince) {
    }

    private record Heard(UUID entityId, Instant lastReceivedAt, Boolean ignition) {
    }

    private record Started(UUID id, Instant startedAt) {
    }

    private final TrackingLocks locks;
    private final JdbcClient jdbc;
    private final EntitySettings settings;
    private final Organizations organizations;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ConditionMonitor(TrackingLocks locks, JdbcClient jdbc, EntitySettings settings, Organizations organizations,
            ApplicationEventPublisher events, Clock clock) {
        this.locks = locks;
        this.jdbc = jdbc;
        this.settings = settings;
        this.organizations = organizations;
        this.events = events;
        this.clock = clock;
    }

    /** The entity's tracker reported, whether or not it knew where it was. */
    void heard(UUID entityId, Instant at, Instant now) {
        jdbc.sql("UPDATE latest_position SET last_received_at = :at WHERE entity_id = :entity AND last_received_at < :at")
                .param("at", Timestamp.from(at)).param("entity", entityId).update();
        jdbc.sql("SELECT started_at FROM entity_condition WHERE entity_id = ? AND type = 'OFFLINE' AND id IS NOT NULL")
                .param(entityId).query(Timestamp.class).optional()
                // UTP may learn only now of a report from before the entity went offline. It ends the condition only if the
                // entity has not been silent for too long since.
                .filter(startedAt -> !startedAt.toInstant().isAfter(at) || !isSilent(entityId, now))
                .ifPresent(startedAt -> end(entityId, Type.OFFLINE, at));
    }

    private boolean isSilent(UUID entityId, Instant now) {
        var reactivatedAt = reactivatedAt(organizations.suspensions());
        return settings.tracked(now).stream().filter(entity -> entity.entityId().equals(entityId))
                .anyMatch(entity -> silentSince(entity, reactivatedAt, now).isPresent());
    }

    /** Recording may have stopped during a suspension, so silence counts only from its end. */
    private static Instant reactivatedAt(Suspensions suspensions) {
        return suspensions.lastEnd().orElse(Instant.EPOCH);
    }

    @EventListener
    void on(EntityUnarchived event) {
        locks.entity(event.entityId());
        for (var type : Type.values()) {
            end(event.entityId(), type, clock.instant());
        }
    }

    /** Receives no late positions, so these neither start nor end a condition. */
    @Override
    public void process(UUID entityId, List<Position> positions) {
        var limit = settings.speedLimitKmh(entityId);
        for (var position : positions) {
            var at = position.recordedAt();
            var battery = position.batteryPercentage();
            if (battery != null && (battery <= LOW_BATTERY_PERCENTAGE || battery >= RECOVERED_BATTERY_PERCENTAGE)) {
                observe(entityId, Type.LOW_BATTERY, battery <= LOW_BATTERY_PERCENTAGE, at, false);
            }
            if (limit.isEmpty()) {
                end(entityId, Type.OVERSPEED, at);
            } else if (position.speedKmh() != null) {
                observe(entityId, Type.OVERSPEED, position.speedKmh() > limit.get(), at, true);
            }
        }
    }

    /**
     * @param holds what this position says
     * @param confirm whether to believe a change only when the next position says the same
     */
    private void observe(UUID entityId, Type type, boolean holds, Instant at, boolean confirm) {
        var state = jdbc.sql("SELECT id, pending_since FROM entity_condition WHERE entity_id = ? AND type = ?")
                .params(entityId, type.name()).query(State.class).optional().orElse(new State(null, null));
        if (holds == (state.id() != null)) {
            if (state.pendingSince() != null) {
                pend(entityId, type, null);
            }
        } else if (confirm && state.pendingSince() == null) {
            pend(entityId, type, at);
        } else {
            var since = confirm ? state.pendingSince() : at;
            if (holds) {
                start(entityId, type, since);
            } else {
                end(entityId, type, since);
            }
        }
    }

    private void pend(UUID entityId, Type type, Instant since) {
        jdbc.sql("""
                        INSERT INTO entity_condition (organization_id, entity_id, type, pending_since)
                        VALUES (:organization, :entity, :type, :since)
                        ON CONFLICT (entity_id, type) DO UPDATE SET pending_since = EXCLUDED.pending_since
                        """)
                .param("organization", Tenant.id()).param("entity", entityId).param("type", type.name())
                .param("since", since == null ? null : Timestamp.from(since)).update();
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT1M}", fixedDelayString = "PT1M")
    void checkForSilence() {
        organizations.forEach(() -> {
            var suspensions = organizations.suspensions();
            if (suspensions.active()) {
                return;
            }
            var now = clock.instant();
            var reactivatedAt = reactivatedAt(suspensions);
            var tracked = settings.tracked(now).stream()
                    .collect(Collectors.toMap(EntitySettings.Tracked::entityId, Function.identity(), (a, b) -> a, TreeMap::new));
            tracked.forEach((entityId, entity) -> {
                if (silentSince(entity, reactivatedAt, now).isPresent()) {
                    locks.entity(entityId);
                    // Asked again, because a position may have arrived just before the lock.
                    silentSince(entity, reactivatedAt, now).ifPresent(since -> start(entityId, Type.OFFLINE, since));
                }
            });
            // Without a tracker there is nothing left to wait for.
            jdbc.sql("SELECT entity_id FROM entity_condition WHERE type = 'OFFLINE' AND id IS NOT NULL").query(UUID.class).list()
                    .stream().filter(entityId -> !tracked.containsKey(entityId)).forEach(entityId -> end(entityId, Type.OFFLINE, now));
        });
    }

    /** @return when the entity became offline, if it is; empty as well while it has never reported */
    private Optional<Instant> silentSince(EntitySettings.Tracked entity, Instant reactivatedAt, Instant now) {
        return jdbc.sql("SELECT entity_id, last_received_at, ignition FROM latest_position WHERE entity_id = ?")
                .param(entity.entityId()).query(Heard.class).optional()
                .map(heard -> {
                    var from = Collections.max(List.of(heard.lastReceivedAt(), entity.trackedSince(), reactivatedAt));
                    var allowed = entity.offlineAfter() != null ? entity.offlineAfter()
                            : Boolean.TRUE.equals(heard.ignition()) ? OFFLINE_WITH_IGNITION : OFFLINE_OTHERWISE;
                    return from.plus(allowed);
                })
                .filter(since -> !since.isAfter(now));
    }

    private void start(UUID entityId, Type type, Instant at) {
        var id = UUID.randomUUID();
        var started = jdbc.sql("""
                        INSERT INTO entity_condition AS c (organization_id, entity_id, type, id, started_at) VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (entity_id, type) DO UPDATE
                            SET id = EXCLUDED.id, started_at = EXCLUDED.started_at, pending_since = NULL WHERE c.id IS NULL
                        """)
                .params(Tenant.id(), entityId, type.name(), id, Timestamp.from(at)).update() == 1;
        if (started) {
            events.publishEvent(new ConditionChanged(Tenant.id(), id, entityId, type, at, null));
        }
    }

    /** Also forgets a start that was waiting for one more position. */
    private void end(UUID entityId, Type type, Instant at) {
        jdbc.sql("""
                        UPDATE entity_condition SET id = NULL, started_at = NULL, pending_since = NULL
                        WHERE entity_id = ? AND type = ? AND (id IS NOT NULL OR pending_since IS NOT NULL) RETURNING old.id, old.started_at
                        """)
                .params(entityId, type.name()).query(Started.class).optional().filter(started -> started.id() != null)
                .ifPresent(started -> events.publishEvent(new ConditionChanged(Tenant.id(), started.id(), entityId, type,
                        started.startedAt(), at.isBefore(started.startedAt()) ? started.startedAt() : at)));
    }
}
