package com.utp.integrations.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;

import com.utp.fleet.SourceDirectory;
import com.utp.organization.Tenant;
import com.utp.tracking.IncomingPosition;
import com.utp.tracking.PositionIngestion;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Keeps Traccar's list of trackers complete, and fetches the positions that it failed to forward. */
@Component
class TraccarSync {

    private static final Logger log = LoggerFactory.getLogger(TraccarSync.class);
    private static final String PROVIDER = "traccar";

    private static final Duration OVERLAP = Duration.ofHours(1);
    private static final Duration OUTAGE = Duration.ofMinutes(25);
    private static final Duration OVERLAP_WHEN_DEEP = Duration.ofHours(25);
    private static final Duration TRACCAR_KEEPS = Duration.ofDays(14);
    private static final int BATCH = 500;
    /** Traccar tries again by itself. While UTP restarts it needs about this long, and what it still delivers is not missing. */
    private static final Duration FORWARDING_TAKES = Duration.ofMinutes(2);

    private final TraccarClient traccar;
    private final SourceDirectory sources;
    private final PositionIngestion ingestion;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Counter recovered;
    private final Counter missing;

    TraccarSync(TraccarClient traccar, SourceDirectory sources, PositionIngestion ingestion, JdbcClient jdbc, Clock clock,
            MeterRegistry metrics) {
        this.recovered = metrics.counter("utp.positions.recovered");
        this.missing = metrics.counter("utp.positions.missing");
        this.traccar = traccar;
        this.sources = sources;
        this.ingestion = ingestion;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Traccar accepts only trackers it knows. A job, so that registering one in UTP works while Traccar is down. */
    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT15S}", fixedDelayString = "PT30S")
    void registerTrackers() {
        attempt("Registering trackers", () -> {
            var missing = new ArrayList<>(sources.externalIds(PROVIDER));
            missing.removeAll(traccar.devices().keySet());
            missing.forEach(traccar::createDevice);
        });
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT30S}", fixedDelayString = "PT10M")
    void reconcile() {
        attempt("Reconciliation", () -> {
            var now = clock.instant();
            var last = jdbc.sql("SELECT succeeded_at FROM reconciliation WHERE provider = ?").param(PROVIDER)
                    .query(Timestamp.class).optional().map(Timestamp::toInstant).orElse(now.minus(TRACCAR_KEEPS));
            // Traccar searches by the time of recording, but a tracker without coverage delivers days later. So after an
            // outage, and once a day, this reads all that Traccar has and picks what it received since.
            var deep = Duration.between(last, now).compareTo(OUTAGE) > 0
                    || !last.truncatedTo(ChronoUnit.DAYS).equals(now.truncatedTo(ChronoUnit.DAYS));
            var receivedSince = last.minus(deep ? OVERLAP_WHEN_DEEP : OVERLAP);
            var from = deep ? now.minus(TRACCAR_KEEPS) : receivedSince;

            var complete = true;
            for (var device : traccar.devices().entrySet()) {
                try {
                    reconcile(device.getKey(), device.getValue(), from, now, receivedSince);
                } catch (RuntimeException e) {
                    complete = false;
                    log.warn("Reconciling one tracker failed and will be tried again: {}", e.getClass().getSimpleName());
                }
            }
            if (!complete) {
                // The next run starts from the same moment again.
                return;
            }
            jdbc.sql("""
                            INSERT INTO reconciliation (provider, succeeded_at) VALUES (?, ?)
                            ON CONFLICT (provider) DO UPDATE SET succeeded_at = EXCLUDED.succeeded_at
                            """)
                    .params(PROVIDER, Timestamp.from(now)).update();
        });
    }

    private void reconcile(String uniqueId, long device, Instant from, Instant to, Instant receivedSince) {
        var source = sources.find(PROVIDER, uniqueId);
        if (source.isEmpty() || source.get().revokedAt() != null && source.get().revokedAt().isBefore(from)) {
            return;
        }
        var registered = Tenant.callAs(source.get().organizationId(), () -> sources.registeredAt(source.get().sourceId()));
        // What it sent before may have belonged to someone else, and is not for its new owner.
        var since = registered.isAfter(receivedSince) ? registered : receivedSince;
        int found = 0;
        // Day by day, so that a long outage does not fill the memory.
        for (var start = from; start.isBefore(to); start = start.plus(Duration.ofDays(1))) {
            var end = start.plus(Duration.ofDays(1));
            var positions = traccar.positions(device, start, end.isBefore(to) ? end : to).stream()
                    .filter(position -> !position.serverTime().toInstant().isBefore(since))
                    // Time has passed since, so ingestion could no longer tell that this was in the future.
                    .filter(position -> !position.fixTime().isAfter(position.serverTime().plus(SourceDirectory.CLOCK_TOLERANCE)))
                    .map(position -> position.toIncoming(uniqueId))
                    .sorted(Comparator.comparing(IncomingPosition::recordedAt)).toList();
            for (int i = 0; i < positions.size(); i += BATCH) {
                var fresh = ingestion.ingest(positions.subList(i, Math.min(i + BATCH, positions.size())));
                found += fresh.size();
                missing.increment(Tenant.callAs(source.get().organizationId(), () -> fresh.stream()
                        .filter(position -> position.reportedAt().isBefore(to.minus(FORWARDING_TAKES)))
                        // Forwarded, but its tracker was assigned only later.
                        .filter(position -> !ingestion.wasQuarantined(source.get().sourceId(), position)).count()));
            }
        }
        if (found > 0) {
            recovered.increment(found);
            log.info("Recovered {} positions that Traccar had not forwarded", found);
        }
    }

    private void attempt(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            // Only the kind of failure, because a message may quote a response with coordinates.
            log.warn("{} failed and will be tried again: {}", what, e.getClass().getSimpleName());
        }
    }
}
