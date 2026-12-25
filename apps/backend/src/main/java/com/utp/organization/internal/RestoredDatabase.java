package com.utp.organization.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.utp.audit.Audit;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.organization.IdentityProvider;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Notices that UTP starts on a database that is older than its list of removals, and removes everything again (ADR-0022).
 * This happens before the web server and the scheduled jobs start. If it fails, UTP does not start at all, so nobody can
 * use it and Traccar cannot deliver, until a later start succeeds.
 */
@Component
class RestoredDatabase implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(RestoredDatabase.class);
    /** Longer than {@link #completeList} needs to write what an interrupted UTP did not. */
    private static final Duration SURELY_WRITTEN = Duration.ofHours(1);

    private final Removals removals;
    private final Map<String, RepeatableRemoval> kinds;
    private final RetentionJob retention;
    private final IdentityProvider identities;
    private final Organizations organizations;
    private final Audit audit;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private volatile boolean running;

    RestoredDatabase(Removals removals, List<RepeatableRemoval> kinds, RetentionJob retention, IdentityProvider identities,
            Organizations organizations, Audit audit, JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        this.removals = removals;
        this.kinds = kinds.stream().collect(Collectors.toMap(RepeatableRemoval::kind, Function.identity()));
        this.retention = retention;
        this.identities = identities;
        this.organizations = organizations;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Override
    public void start() {
        var all = jdbc.sql("SELECT id FROM organization").query(UUID.class).list();
        var hourAgo = clock.instant().minus(SURELY_WRITTEN);
        if (removals.nothingListed() && all.stream().anyMatch(id -> Tenant.callAs(id, () -> removals.anyBefore(hourAgo)))) {
            throw new IllegalStateException("The list of removals is empty, but the database says that there were some. "
                    + "Bring the list back before UTP starts. If it is lost, see docs/runbooks/restore.md.");
        }
        var listed = byOrganization();
        var unknown = new LinkedHashMap<UUID, List<Removal>>();
        // An organization that the restored database does not know has nothing left to remove.
        for (var id : all) {
            var missing = Tenant.callAs(id, () -> removals.unknown(listed.getOrDefault(id, List.of())));
            if (!missing.isEmpty()) {
                unknown.put(id, missing);
            }
        }
        if (!unknown.isEmpty()) {
            var newest = unknown.values().stream().flatMap(List::stream).map(Removal::recordedAt).max(Comparator.naturalOrder());
            log.warn("The database was restored: it lacks {} removals, the last from {}. UTP stays closed until they are done again",
                    unknown.values().stream().mapToInt(List::size).sum(), newest.orElseThrow());
            repeat(all, unknown);
            log.warn("All removals are done again, and UTP opens");
        }
        running = true;
    }

    private void repeat(List<UUID> all, Map<UUID, List<Removal>> unknown) {
        unknown.forEach((id, missing) -> Tenant.runAs(id, () -> last(missing).forEach(this::repeat)));
        for (var id : all) {
            Tenant.runAs(id, () -> {
                retention.delete(clock.instant());
                if (transaction.execute(status -> jdbc.sql("""
                        SELECT count(*) > 0 AND count(*) FILTER (WHERE role = 'ADMIN') = 0 FROM member WHERE invited_until IS NULL
                        """).query(Boolean.class).single())) {
                    log.warn("Organization {} has no administrator. See docs/runbooks/restore.md", id);
                }
            });
        }
        // Someone may have signed out since, for example on a stolen device.
        identities.endAllSessions();
        // Last, because from then on this database no longer counts as restored.
        unknown.forEach((id, missing) -> Tenant.runAs(id, () -> transaction.executeWithoutResult(status -> missing.forEach(removals::add))));
    }

    /** The last about each subject, in the order in which they happened. */
    private static List<Removal> last(List<Removal> missing) {
        record Subject(String kind, UUID id) {
        }
        return missing.stream().collect(Collectors.toMap(removal -> new Subject(removal.kind(), removal.subject()), Function.identity(),
                        BinaryOperator.maxBy(Comparator.comparing(Removal::recordedAt))))
                .values().stream().sorted(Comparator.comparing(Removal::recordedAt)).toList();
    }

    private void repeat(Removal removal) {
        var kind = kinds.get(removal.kind());
        if (kind == null) {
            throw new IllegalStateException("A newer version of UTP recorded " + removal.kind() + ". Start that version");
        }
        transaction.executeWithoutResult(status -> {
            // A file can arrive after newer ones, for example from the copy. The database knows better then.
            if (!removals.superseded(removal) && kind.repeat(removal)) {
                audit.record(removal.organizationId(), null, "REAPPLIED_" + removal.kind());
            }
        });
    }

    private Map<UUID, List<Removals.Listed>> byOrganization() {
        return removals.listed().stream().collect(Collectors.groupingBy(Removals.Listed::organizationId));
    }

    /** Usually finds nothing to do, because each entry is written right after its change. */
    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT10S}", fixedDelayString = "PT1M")
    void completeList() {
        var listed = byOrganization();
        organizations.forEach(() -> removals.complete(listed.getOrDefault(Tenant.id(), List.of())));
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Before the web server, whose phase is near the highest. Scheduled jobs start after all phases. */
    @Override
    public int getPhase() {
        return 0;
    }
}
