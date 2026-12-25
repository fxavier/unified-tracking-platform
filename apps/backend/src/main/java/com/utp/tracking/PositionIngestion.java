package com.utp.tracking;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import com.utp.audit.Erasures;
import com.utp.fleet.SourceDirectory;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Stores what the sources report. Returning normally means the positions are safe, so the provider need not retry. */
@Component
public class PositionIngestion {

    private static final Duration MAXIMUM_AGE = Duration.ofDays(30);

    private final SourceDirectory sources;
    private final List<PositionBatchProcessor> processors;
    private final ConditionMonitor conditions;
    private final TrackingLocks locks;
    private final Erasures erasures;
    private final Organizations organizations;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;
    private final Counter unknown;
    private final Counter stored;
    private final Counter quarantined;

    private record Outcome(List<IncomingPosition> stored, int quarantined) {
    }

    PositionIngestion(SourceDirectory sources, List<PositionBatchProcessor> processors, ConditionMonitor conditions,
            TrackingLocks locks, Erasures erasures, Organizations organizations, JdbcClient jdbc, TransactionTemplate transaction, JsonMapper json,
            Clock clock, MeterRegistry metrics) {
        this.locks = locks;
        this.erasures = erasures;
        this.organizations = organizations;
        this.sources = sources;
        this.processors = processors;
        this.conditions = conditions;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
        this.clock = clock;
        this.unknown = metrics.counter("utp.positions.unknown_source");
        this.stored = metrics.counter("utp.positions.stored");
        this.quarantined = metrics.counter("utp.positions.quarantined");
    }

    /** @return those that were new to UTP and are now stored */
    public List<IncomingPosition> ingest(List<IncomingPosition> positions) {
        var fresh = new ArrayList<IncomingPosition>();
        var batches = positions.stream()
                .collect(Collectors.groupingBy(position -> List.of(position.provider(), position.externalId())));
        for (var batch : batches.entrySet()) {
            var source = sources.find(batch.getKey().getFirst(), batch.getKey().getLast());
            var owned = batch.getValue().stream()
                    .filter(position -> source.isPresent() && source.get().owns(position.recordedAt())).toList();
            // Nothing about the others is kept, because they belong to nobody, or to an organization that had the tracker before.
            unknown.increment(batch.getValue().size() - owned.size());
            // Judged apart from the place, which may be an old one that the tracker had with a previous owner.
            var reportedAt = batch.getValue().stream().map(IncomingPosition::reportedAt)
                    .filter(at -> source.isPresent() && source.get().owns(at)).max(Comparator.naturalOrder());
            if (!owned.isEmpty() || reportedAt.isPresent()) {
                var outcome = Tenant.callAs(source.get().organizationId(), () ->
                        transaction.execute(status -> store(source.get().sourceId(), batch.getKey().getLast(), owned, reportedAt)));
                fresh.addAll(outcome.stored());
                stored.increment(outcome.stored().size());
                quarantined.increment(outcome.quarantined());
            }
        }
        return fresh;
    }

    /** Whether it had reached UTP before, which could not use it then. Within the organization that has the source. */
    public boolean wasQuarantined(UUID sourceId, IncomingPosition position) {
        return transaction.execute(status -> jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM position_quarantine WHERE source_id = ? AND recorded_at = ? AND event_id = ?)
                        """)
                .params(sourceId, Timestamp.from(position.recordedAt()), position.eventId()).query(Boolean.class).single());
    }

    /** @param lastReport when the tracker last reported, whether or not UTP can use or already has what it sent */
    private Outcome store(UUID sourceId, String externalId, List<IncomingPosition> batch, Optional<Instant> lastReport) {
        var now = clock.instant();
        locks.source(externalId);
        var erased = erasures.ofSource(externalId);
        var suspensions = organizations.suspensions();
        int quarantined = 0;
        // Sorted by entity, so that two transactions always take the locks below in the same order.
        var byEntity = new TreeMap<UUID, List<IncomingPosition>>();
        for (var position : batch) {
            // Before anything is stored, the quarantine included.
            if (erased.test(position.recordedAt()) || suspensions.discard(position.recordedAt(), now)) {
                continue;
            }
            var problem = problemWith(position, now);
            var entity = problem == null ? sources.entityAt(sourceId, position.recordedAt()) : Optional.<UUID>empty();
            if (entity.isPresent()) {
                byEntity.computeIfAbsent(entity.get(), id -> new ArrayList<>()).add(position);
            } else {
                boolean added = quarantine(sourceId, position, problem == null ? "NO_ASSIGNMENT" : problem, now);
                // Without a satellite fix nothing is wrong, for example under a roof.
                quarantined += added && position.hasFix() ? 1 : 0;
            }
        }
        // Reconciliation and repeated deliveries bring reports that UTP already has. Their time says that they are old.
        var reportedAt = lastReport.map(at -> noLaterThan(now, at))
                .filter(at -> !erased.test(at) && !suspensions.discard(at, now));
        var carrier = reportedAt.flatMap(at -> sources.entityAt(sourceId, at));
        // Also when there is nothing to store for it, so that its lock is taken in order.
        carrier.ifPresent(entityId -> byEntity.computeIfAbsent(entityId, id -> new ArrayList<>()));
        var all = new ArrayList<IncomingPosition>();
        for (var entry : byEntity.entrySet()) {
            var entityId = entry.getKey();
            locks.entity(entityId);
            // An erasure can remove the latest position and leave older ones.
            var latest = jdbc.sql("""
                            SELECT coalesce((SELECT recorded_at FROM latest_position WHERE entity_id = :entity),
                                (SELECT max(recorded_at) FROM position WHERE entity_id = :entity))
                            """).param("entity", entityId)
                    .query(Timestamp.class).optional().map(Timestamp::toInstant).orElse(Instant.MIN);
            var erasedForEntity = erasures.ofEntity(entityId);
            var stored = entry.getValue().stream()
                    .filter(position -> !erasedForEntity.test(position.recordedAt()))
                    .sorted(Comparator.comparing(IncomingPosition::recordedAt))
                    .filter(position -> insert(sourceId, entityId, position, now))
                    .toList();
            var fresh = stored.stream()
                    .filter(position -> position.recordedAt().isAfter(latest))
                    .toList();
            if (!fresh.isEmpty()) {
                updateLatest(sourceId, entityId, fresh.getLast(), now);
                var positions = fresh.stream().map(position -> toPosition(entityId, position)).toList();
                processors.forEach(processor -> processor.process(entityId, positions));
            }
            if (carrier.filter(entityId::equals).isPresent()) {
                conditions.heard(entityId, reportedAt.get(), now);
            }
            all.addAll(stored);
        }
        reportedAt.ifPresent(at -> sources.reported(sourceId, at));
        return new Outcome(all, quarantined);
    }

    /** The provider's clock may be slightly ahead. */
    private static Instant noLaterThan(Instant now, Instant at) {
        return at.isAfter(now) ? now : at;
    }

    private static String problemWith(IncomingPosition position, Instant now) {
        if (!position.hasFix()) {
            return "NO_FIX";
        }
        // Written so that NaN fails too.
        if (!(Math.abs(position.latitude()) <= 90 && Math.abs(position.longitude()) <= 180)) {
            return "INVALID_COORDINATES";
        }
        if (position.recordedAt().isAfter(now.plus(SourceDirectory.CLOCK_TOLERANCE))) {
            return "IN_THE_FUTURE";
        }
        if (position.recordedAt().isBefore(now.minus(MAXIMUM_AGE))) {
            return "TOO_OLD";
        }
        return inRange(position.speedKmh(), 0, 1000) && inRange(position.heading(), 0, 359.9999)
                && inRange(position.accuracyMeters(), 0, 1_000_000) && inRange(position.altitudeMeters(), -1000, 20_000)
                && inRange(position.batteryPercentage(), 0, 100) && inRange(position.odometerMeters(), 0, Long.MAX_VALUE)
                ? null : "INVALID_TELEMETRY";
    }

    private static boolean inRange(Number value, double minimum, double maximum) {
        return value == null || (value.doubleValue() >= minimum && value.doubleValue() <= maximum);
    }

    /** @return false when the position was already stored */
    private boolean insert(UUID sourceId, UUID entityId, IncomingPosition position, Instant now) {
        return jdbc.sql("""
                        INSERT INTO position (organization_id, entity_id, source_id, event_id, recorded_at, received_at, location,
                            accuracy_meters, speed_kmh, heading, altitude_meters, battery_percentage, ignition, odometer_meters)
                        VALUES (?, ?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT DO NOTHING
                        """)
                .params(Tenant.id(), entityId, sourceId, position.eventId(), Timestamp.from(position.recordedAt()),
                        Timestamp.from(now), position.longitude(), position.latitude(), position.accuracyMeters(),
                        position.speedKmh(), position.heading(), position.altitudeMeters(), position.batteryPercentage(),
                        position.ignition(), position.odometerMeters())
                .update() == 1;
    }

    private void updateLatest(UUID sourceId, UUID entityId, IncomingPosition position, Instant now) {
        // Replaces every column, so an old speed or battery level never stays beside a new location.
        jdbc.sql("""
                        INSERT INTO latest_position (entity_id, organization_id, source_id, recorded_at, received_at, location,
                            accuracy_meters, speed_kmh, heading, battery_percentage, ignition, last_received_at)
                        VALUES (?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (entity_id) DO UPDATE SET source_id = EXCLUDED.source_id,
                            recorded_at = EXCLUDED.recorded_at, received_at = EXCLUDED.received_at,
                            location = EXCLUDED.location, accuracy_meters = EXCLUDED.accuracy_meters,
                            speed_kmh = EXCLUDED.speed_kmh, heading = EXCLUDED.heading,
                            battery_percentage = EXCLUDED.battery_percentage, ignition = EXCLUDED.ignition
                        WHERE latest_position.recorded_at < EXCLUDED.recorded_at
                        """)
                .params(entityId, Tenant.id(), sourceId, Timestamp.from(position.recordedAt()), Timestamp.from(now),
                        position.longitude(), position.latitude(), position.accuracyMeters(), position.speedKmh(),
                        position.heading(), position.batteryPercentage(), position.ignition(), Timestamp.from(noLaterThan(now, position.reportedAt())))
                .update();
    }

    /** @return false when it was already there */
    private boolean quarantine(UUID sourceId, IncomingPosition position, String reason, Instant now) {
        return jdbc.sql("""
                        INSERT INTO position_quarantine (id, organization_id, source_id, event_id, recorded_at, reason, payload, received_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT DO NOTHING
                        """)
                .params(UUID.randomUUID(), Tenant.id(), sourceId, position.eventId(), Timestamp.from(position.recordedAt()),
                        reason, json.writeValueAsString(position), Timestamp.from(now))
                .update() == 1;
    }

    private static Position toPosition(UUID entityId, IncomingPosition p) {
        return new Position(entityId, p.recordedAt(), p.latitude(), p.longitude(), p.accuracyMeters(), p.speedKmh(),
                p.heading(), p.batteryPercentage(), p.ignition(), p.odometerMeters());
    }
}
