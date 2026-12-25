package com.utp.organization.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.utp.audit.ExpiringData;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Deletes every night what an organization no longer wants kept (ADR-013). Suspended organizations are no exception. */
@Component
class RetentionJob implements RepeatableRemoval {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);
    private static final ZoneId ZONE = ZoneId.of("Africa/Maputo");
    private static final LocalTime NIGHT = LocalTime.of(2, 0);
    private static final Duration OVERDUE = Duration.ofHours(26);

    private static final String KIND = "RETENTION";

    /** @param before what was older than this was deleted */
    record Deleted(Instant before) {
    }

    private final Organizations organizations;
    private final Removals removals;
    private final List<ExpiringData> kinds;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;

    RetentionJob(Organizations organizations, List<ExpiringData> kinds, JdbcClient jdbc, TransactionTemplate transaction,
            JsonMapper json, Clock clock, Removals removals) {
        this.removals = removals;
        this.organizations = organizations;
        this.kinds = kinds;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
        this.clock = clock;
    }

    /** Asks every hour, so that a night when UTP was down, or a run that was cut short, is made up for. */
    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT5M}", fixedDelayString = "PT1H")
    void run() {
        organizations.forEachOutsideTransaction(() -> {
            var now = clock.instant();
            var last = transaction.execute(status -> jdbc.sql("""
                            SELECT greatest(o.created_at, (SELECT max(completed_at) FROM retention_run)) FROM organization o WHERE id = ?
                            """)
                    .param(Tenant.id()).query(Timestamp.class).single()).toInstant();
            if (last.isBefore(now.minus(OVERDUE))) {
                log.error("Expired data of organization {} was last deleted at {}", Tenant.id(), last);
            }
            if (last.isBefore(lastNight(now))) {
                delete(now);
            }
        });
    }

    private static Instant lastNight(Instant now) {
        var today = now.atZone(ZONE).toLocalDate().atTime(NIGHT).atZone(ZONE).toInstant();
        return today.isAfter(now) ? today.minus(Duration.ofDays(1)) : today;
    }

    /** Deletes what has expired for the current organization. */
    void delete(Instant now) {
        int days = transaction.execute(status ->
                jdbc.sql("SELECT retention_days FROM organization WHERE id = ?").param(Tenant.id()).query(Integer.class).single());
        var expired = now.minus(Duration.ofDays(days));
        var deleted = delete(expired, now);
        var run = UUID.randomUUID();
        transaction.executeWithoutResult(status -> {
            jdbc.sql("INSERT INTO retention_run (id, organization_id, completed_at, deleted) VALUES (?, ?, ?, ?::jsonb)")
                    .params(run, Tenant.id(), Timestamp.from(clock.instant()), json.writeValueAsString(deleted)).update();
            // Each run by itself, because the period may be longer again by the time the database is restored.
            removals.record(Tenant.id(), KIND, run, new Deleted(expired));
        });
    }

    private Map<String, Integer> delete(Instant expired, Instant now) {
        var deleted = new LinkedHashMap<String, Integer>();
        for (var kind : kinds) {
            int batch;
            do {
                // Short transactions, so that ingestion never waits and an interruption loses little.
                batch = transaction.execute(status -> kind.deleteBatch(expired, now));
                deleted.merge(kind.name(), batch, Integer::sum);
            } while (batch >= ExpiringData.BATCH);
        }
        return deleted;
    }

    @Override
    public String kind() {
        return KIND;
    }

    /** Nothing that anybody did, so not worth an audit record. */
    @Override
    public boolean repeat(Removal removal) {
        delete(removals.state(removal, Deleted.class).before(), clock.instant());
        return false;
    }
}
