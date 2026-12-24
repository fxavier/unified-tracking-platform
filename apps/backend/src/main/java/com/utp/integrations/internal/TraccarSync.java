package com.utp.integrations.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;

import com.utp.fleet.SourceDirectory;
import com.utp.organization.Tenant;
import com.utp.tracking.IncomingPosition;
import com.utp.tracking.PositionIngestion;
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
    /** During an outage, trackers may also have delivered positions recorded long before it. */
    private static final Duration OVERLAP_AFTER_OUTAGE = Duration.ofHours(24);
    private static final Duration TRACCAR_KEEPS = Duration.ofDays(14);
    private static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(5);
    private static final int BATCH = 500;

    private final TraccarClient traccar;
    private final SourceDirectory sources;
    private final PositionIngestion ingestion;
    private final JdbcClient jdbc;
    private final Clock clock;

    TraccarSync(TraccarClient traccar, SourceDirectory sources, PositionIngestion ingestion, JdbcClient jdbc, Clock clock) {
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
            var outage = Duration.between(last, now).compareTo(OUTAGE) > 0;
            var wanted = last.minus(outage ? OVERLAP_AFTER_OUTAGE : OVERLAP);
            var oldest = now.minus(TRACCAR_KEEPS);
            var from = wanted.isBefore(oldest) ? oldest : wanted;

            int recovered = 0;
            for (var device : traccar.devices().entrySet()) {
                recovered += reconcile(device.getKey(), device.getValue(), from, now);
            }
            if (recovered > 0) {
                log.info("Recovered {} positions that Traccar had not forwarded", recovered);
            }
            jdbc.sql("""
                            INSERT INTO reconciliation (provider, succeeded_at) VALUES (?, ?)
                            ON CONFLICT (provider) DO UPDATE SET succeeded_at = EXCLUDED.succeeded_at
                            """)
                    .params(PROVIDER, Timestamp.from(now)).update();
        });
    }

    private int reconcile(String uniqueId, long device, Instant from, Instant to) {
        var source = sources.find(PROVIDER, uniqueId);
        if (source.isEmpty()) {
            return 0;
        }
        var registered = Tenant.callAs(source.get().organizationId(), () -> sources.registeredAt(source.get().sourceId()));
        int recovered = 0;
        // Day by day, so that a long outage does not fill the memory.
        for (var start = from; start.isBefore(to); start = start.plus(Duration.ofDays(1))) {
            var end = start.plus(Duration.ofDays(1));
            var positions = traccar.positions(device, start, end.isBefore(to) ? end : to).stream()
                    // A tracker may have belonged to someone else before. What it sent then is not for its new owner.
                    .filter(position -> !position.serverTime().toInstant().isBefore(registered))
                    // Time has passed since, so ingestion could no longer tell that this was in the future.
                    .filter(position -> !position.fixTime().isAfter(position.serverTime().plus(CLOCK_TOLERANCE)))
                    .map(position -> position.toIncoming(uniqueId))
                    .sorted(Comparator.comparing(IncomingPosition::recordedAt)).toList();
            for (int i = 0; i < positions.size(); i += BATCH) {
                recovered += ingestion.ingest(positions.subList(i, Math.min(i + BATCH, positions.size())));
            }
        }
        return recovered;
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
