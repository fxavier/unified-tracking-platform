package com.utp.audit;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Erases an entity's data for a period, and remembers the period so that the data never comes back. */
@Component
@Transactional
public class Erasures implements RepeatableRemoval {

    private static final String KIND = "ERASURE";
    /** A tracker may deliver what it recorded without coverage this long afterwards. */
    private static final Duration LATE_DELIVERY = Duration.ofDays(30);

    public record Status(UUID id, UUID entityId, Instant from, Instant to, Instant requestedAt, Instant completedAt) {
    }

    /** What the provider still has to delete. {@code from} is included and {@code to} is not. */
    public record ProviderPeriod(UUID erasureId, String externalId, Instant from, Instant to) {
    }

    record State(UUID requestedBy, Instant requestedAt, Erasure erasure) {
    }

    private record Period(Instant from, Instant to) {
    }

    private final JdbcClient jdbc;
    private final List<EntityDataHolder> holders;
    private final Audit audit;
    private final Clock clock;
    private final Removals removals;

    Erasures(JdbcClient jdbc, List<EntityDataHolder> holders, Audit audit, Clock clock, Removals removals) {
        this.removals = removals;
        this.jdbc = jdbc;
        this.holders = holders;
        this.audit = audit;
        this.clock = clock;
    }

    public void erase(UUID organizationId, UUID requestedBy, Erasure erasure) {
        var now = clock.instant();
        erase(organizationId, requestedBy, now, erasure);
        removals.record(organizationId, KIND, erasure.id(), new State(requestedBy, now, erasure));
    }

    /** Everything about an entity that is about to be deleted itself, which has been erased or has expired already. */
    public void eraseRemains(UUID entityId) {
        var all = new Erasure(UUID.randomUUID(), entityId, Erasure.BEGINNING, clock.instant().plus(Duration.ofDays(1)), List.of());
        holders.forEach(holder -> holder.erase(all));
    }

    @Override
    public String kind() {
        return KIND;
    }

    /** Also for an entity that does not exist, whose positions could still arrive. */
    @Override
    public boolean repeat(Removal removal) {
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM erasure WHERE id = ?)").param(removal.subject()).query(Boolean.class).single()) {
            return false;
        }
        var state = removals.state(removal, State.class);
        erase(removal.organizationId(), state.requestedBy(), state.requestedAt(), state.erasure());
        return true;
    }

    private void erase(UUID organizationId, UUID requestedBy, Instant requestedAt, Erasure erasure) {
        holders.forEach(holder -> holder.erase(erasure));
        var now = Timestamp.from(requestedAt);
        jdbc.sql("""
                        INSERT INTO erasure (id, organization_id, entity_id, period, requested_by, requested_at, completed_at)
                        VALUES (:id, :organization, :entity, tstzrange(:from, :to), :by, :now, CAST(:completed AS timestamptz))
                        """)
                .param("id", erasure.id()).param("organization", organizationId).param("entity", erasure.entityId())
                .param("from", Timestamp.from(erasure.from())).param("to", Timestamp.from(erasure.to()))
                .param("by", requestedBy).param("now", now).param("completed", erasure.sources().isEmpty() ? now : null).update();
        for (var source : erasure.sources()) {
            jdbc.sql("INSERT INTO erased_source_period (organization_id, erasure_id, external_id, period) VALUES (?, ?, ?, tstzrange(?, ?))")
                    .params(organizationId, erasure.id(), source.externalId(), Timestamp.from(source.from()), Timestamp.from(source.to()))
                    .update();
        }
        audit.recordView(organizationId, requestedBy, "DATA_ERASED", erasure.entityId(), erasure.from(), erasure.to(), null);
    }

    @Transactional(readOnly = true)
    public List<Status> all() {
        return jdbc.sql("""
                        SELECT id, entity_id, lower(period) AS "from", upper(period) AS "to", requested_at, completed_at
                        FROM erasure ORDER BY requested_at DESC
                        """)
                .query(Status.class).list();
    }

    /** @return tells whether a moment at which this tracker recorded something has been erased */
    @Transactional(readOnly = true)
    public Predicate<Instant> ofSource(String externalId) {
        return within(jdbc.sql("""
                        SELECT lower(period) AS "from", upper(period) AS "to" FROM erased_source_period WHERE external_id = ?
                        """).param(externalId));
    }

    @Transactional(readOnly = true)
    public Predicate<Instant> ofEntity(UUID entityId) {
        return within(jdbc.sql("""
                        SELECT lower(period) AS "from", upper(period) AS "to" FROM erasure WHERE entity_id = ?
                        """).param(entityId));
    }

    private static Predicate<Instant> within(JdbcClient.StatementSpec statement) {
        var periods = statement.query(Period.class).list();
        return moment -> periods.stream().anyMatch(period -> !moment.isBefore(period.from()) && moment.isBefore(period.to()));
    }

    /** Includes finished ones again once a day for a while, because a tracker may have delivered something since. */
    @Transactional(readOnly = true)
    public List<ProviderPeriod> dueInProvider() {
        var now = clock.instant();
        return jdbc.sql("""
                        SELECT s.erasure_id, s.external_id, lower(s.period) AS "from", upper(s.period) AS "to"
                        FROM erased_source_period s JOIN erasure e ON e.id = s.erasure_id
                        WHERE s.provider_erased_at IS NULL OR (s.provider_erased_at < :yesterday AND e.requested_at > :recent)
                        """)
                .param("yesterday", Timestamp.from(now.minus(Duration.ofDays(1))))
                .param("recent", Timestamp.from(now.minus(LATE_DELIVERY))).query(ProviderPeriod.class).list();
    }

    public void erasedInProvider(ProviderPeriod period) {
        var now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE erased_source_period SET provider_erased_at = ? WHERE erasure_id = ? AND external_id = ? AND period = tstzrange(?, ?)")
                .params(now, period.erasureId(), period.externalId(), Timestamp.from(period.from()), Timestamp.from(period.to())).update();
        jdbc.sql("""
                        UPDATE erasure SET completed_at = :now WHERE id = :id AND completed_at IS NULL AND NOT EXISTS (
                            SELECT 1 FROM erased_source_period WHERE erasure_id = :id AND provider_erased_at IS NULL)
                        """)
                .param("now", now).param("id", period.erasureId()).update();
    }
}
