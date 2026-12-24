package com.utp.fleet;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Erasure;
import com.utp.audit.Erasures;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Starts erasures. Knows which trackers were on the entity, and so where else copies may be. */
@Component
public class EntityErasures {

    private final JdbcClient jdbc;
    private final Erasures erasures;
    private final List<EntityInUse> inUse;
    private final Clock clock;

    EntityErasures(JdbcClient jdbc, Erasures erasures, List<EntityInUse> inUse, Clock clock) {
        this.inUse = inUse;
        this.jdbc = jdbc;
        this.erasures = erasures;
        this.clock = clock;
    }

    /**
     * The caller checks that the person may do this.
     *
     * @param from null for everything since the beginning
     * @param to null for now
     */
    @Transactional
    public UUID request(UUID requestedBy, UUID entityId, Instant from, Instant to) {
        var now = clock.instant();
        var start = from == null ? Erasure.BEGINNING : from;
        var end = to == null ? now : to;
        if (!start.isBefore(end) || end.isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The period must end after it starts and not in the future");
        }
        var erasure = new Erasure(UUID.randomUUID(), entityId, start, end, sourcesOf(entityId, start, end));
        erasures.erase(Tenant.id(), requestedBy, erasure);
        return erasure.id();
    }

    private List<Erasure.SourcePeriod> sourcesOf(UUID entityId, Instant from, Instant to) {
        var periods = new ArrayList<>(jdbc.sql("""
                        SELECT s.id AS source_id, s.external_id, lower(a.valid_during * p.period) AS "from", upper(a.valid_during * p.period) AS "to"
                        FROM source_assignment a JOIN tracking_source s ON s.id = a.source_id,
                             (SELECT tstzrange(?, ?) AS period) p
                        WHERE a.entity_id = ? AND a.valid_during && p.period
                        """)
                .params(Timestamp.from(from), Timestamp.from(to), entityId).query(Erasure.SourcePeriod.class).list());
        // An assignment that was ended in the past no longer covers what had been stored by then.
        inUse.stream().flatMap(holder -> holder.storedPeriods(entityId, from, to).stream())
                .filter(stored -> periods.stream().noneMatch(period -> period.sourceId().equals(stored.sourceId())
                        && !stored.from().isBefore(period.from()) && !stored.to().isAfter(period.to())))
                .toList()
                .forEach(stored -> periods.add(new Erasure.SourcePeriod(stored.sourceId(), externalId(stored.sourceId()), stored.from(), stored.to())));
        // What a revoked tracker sent from then on may be another organization's, even when a clock that runs ahead
        // had already stored something of the entity's there.
        return periods.stream()
                .map(period -> new Erasure.SourcePeriod(period.sourceId(), period.externalId(), period.from(), untilRevoked(period)))
                .filter(period -> period.from().isBefore(period.to()))
                .distinct()
                .toList();
    }

    private Instant untilRevoked(Erasure.SourcePeriod period) {
        // least() ignores the null of a tracker that is still in use.
        return jdbc.sql("SELECT least(revoked_at, ?) FROM tracking_source WHERE id = ?")
                .params(Timestamp.from(period.to()), period.sourceId()).query(Timestamp.class).single().toInstant();
    }

    private String externalId(UUID sourceId) {
        return jdbc.sql("SELECT external_id FROM tracking_source WHERE id = ?").param(sourceId).query(String.class).single();
    }
}
