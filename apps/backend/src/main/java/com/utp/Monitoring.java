package com.utp;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.cert.X509Certificate;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import com.utp.audit.Removals;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reports regularly how UTP is doing: one line in the log, with numbers only. The alarms in
 * infrastructure/terraform/utp/monitoring.tf are made from it, and one more from its absence. docs/runbooks/alarms.md
 * explains them.
 */
@Component
class Monitoring {

    private static final Logger log = LoggerFactory.getLogger(Monitoring.class);

    private static final ZoneId ZONE = ZoneId.of("Africa/Maputo");
    private static final LocalTime DAY_STARTS = LocalTime.of(6, 0);
    private static final LocalTime DAY_ENDS = LocalTime.of(18, 0);
    private static final Duration SILENCE = Duration.ofMinutes(15);
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final Duration WAITING = Duration.ofMinutes(10);
    /** As long as AlertEmails tries. */
    private static final Duration EMAILS_ARE_TRIED = Duration.ofHours(24);
    private static final Duration RETENTION_OVERDUE = Duration.ofHours(26);
    private static final Duration LATEST_RENEWAL = Duration.ofDays(30);

    private record Counts(Instant at, double stored, double quarantined, double missing) {
    }

    private record Findings(int trackers, Instant lastReport, Instant firstRegistered, boolean retentionMissed, int emailsUnsent) {
    }

    private final Organizations organizations;
    private final JdbcClient jdbc;
    private final MeterRegistry metrics;
    private final Removals removals;
    private final Clock clock;
    private final List<String> certificates;
    private final String host;
    // shortcut: the last hour is forgotten when the backend restarts. Keep it in the database if that ever hides something.
    private final Deque<Counts> history = new ArrayDeque<>(List.of(new Counts(Instant.MIN, 0, 0, 0)));

    /** @param certificates "host:port" of what shows a certificate to people or trackers; none in development */
    Monitoring(Organizations organizations, JdbcClient jdbc, MeterRegistry metrics, Removals removals, Clock clock,
            @Value("${utp.certificates}") List<String> certificates, @Value("${utp.public-url}") URI publicUrl) {
        this.organizations = organizations;
        this.jdbc = jdbc;
        this.metrics = metrics;
        this.removals = removals;
        this.clock = clock;
        this.certificates = certificates;
        this.host = publicUrl.getHost();
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT2M}", fixedRateString = "PT5M")
    void report() {
        var now = clock.instant();
        int expected = jdbc.sql("SELECT count(*) FROM organization").query(Integer.class).single();
        var findings = new ArrayList<Findings>();
        var unlisted = new ArrayList<UUID>();
        var listed = removals.listed();
        organizations.forEach(() -> {
            findings.add(check(now));
            if (removals.anyUnlisted(listed, now.minus(WAITING))) {
                unlisted.add(Tenant.id());
            }
        });
        if (findings.size() < expected) {
            // The failure is in the log already. Saying nothing raises an alarm; numbers without this organization would not.
            return;
        }
        int trackers = findings.stream().mapToInt(Findings::trackers).sum();
        var last = lastHour(now);

        var numbers = new LinkedHashMap<String, Number>();
        // The alarms: 0 when all is well.
        numbers.put("noPositions", trackers > 0 && silent(findings, now) ? 1 : 0);
        numbers.put("missingPositions", last.missing() * 100 > last.stored() || !reconciledSince(now.minus(WINDOW)) ? 1 : 0);
        numbers.put("quarantine", last.quarantined() * 100 > last.stored() + last.quarantined() ? 1 : 0);
        numbers.put("stuckEvents", jdbc.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND publication_date < ?")
                .param(Timestamp.from(now.minus(WAITING))).query(Integer.class).single());
        numbers.put("retentionMissed", (int) findings.stream().filter(Findings::retentionMissed).count());
        numbers.put("alertEmailsUnsent", findings.stream().mapToInt(Findings::emailsUnsent).sum());
        numbers.put("removalsUnsafe", !unlisted.isEmpty() || removals.copyStoppedBefore(now.minus(WAITING)) ? 1 : 0);
        numbers.put("certificateExpiring", (int) certificates.stream().filter(address -> expiring(address, now)).count());
        // In a container this is the machine's disk.
        var disk = new File("/");
        numbers.put("diskFreePercent", disk.getUsableSpace() * 100 / disk.getTotalSpace());
        // To understand them. The last three are of the last hour.
        numbers.put("trackers", trackers);
        numbers.put("stored", (long) last.stored());
        numbers.put("missing", (long) last.missing());
        numbers.put("quarantined", (long) last.quarantined());

        var line = log.atInfo();
        numbers.forEach(line::addKeyValue);
        line.log("Monitoring {}", numbers);
    }

    /** What only the organization's own transactions can see. */
    private Findings check(Instant now) {
        var suspensions = organizations.suspensions();
        var lastEnd = suspensions.lastEnd().orElse(Instant.MIN);
        var found = jdbc.sql("""
                        SELECT count(*) AS trackers, max(last_received_at) AS last_report, min(created_at) AS first_registered,
                            (SELECT greatest(o.created_at, (SELECT max(completed_at) FROM retention_run)) < :overdue
                                FROM organization o WHERE id = :organization) AS retention_missed,
                            (SELECT count(*) FROM alert WHERE email_due_at IS NOT NULL AND created_at > :tooOld AND created_at < :waiting) AS emails_unsent
                        FROM tracking_source WHERE status = 'ACTIVE'
                        """)
                .param("overdue", Timestamp.from(now.minus(RETENTION_OVERDUE))).param("organization", Tenant.id())
                .param("tooOld", Timestamp.from(now.minus(EMAILS_ARE_TRIED))).param("waiting", Timestamp.from(now.minus(WAITING)))
                .query(Findings.class).single();
        // Nothing is recorded after a month of suspension, and no email is sent during one or before it has ended for a while.
        var recorded = !suspensions.discard(now, now);
        var sent = !suspensions.active() && lastEnd.isBefore(now.minus(WAITING));
        // Silence counts from the end of a suspension at the earliest.
        var lastReport = found.lastReport() != null && found.lastReport().isBefore(lastEnd) ? lastEnd : found.lastReport();
        return new Findings(recorded ? found.trackers() : 0, recorded ? lastReport : null, recorded ? found.firstRegistered() : null,
                found.retentionMissed(), sent ? found.emailsUnsent() : 0);
    }

    private static boolean silent(List<Findings> findings, Instant now) {
        var time = now.atZone(ZONE);
        if (time.toLocalTime().isBefore(DAY_STARTS) || !time.toLocalTime().isBefore(DAY_ENDS)) {
            return false;
        }
        // Until the first report ever, the wait is since a tracker was registered.
        var since = findings.stream().map(Findings::lastReport).filter(Objects::nonNull).max(Instant::compareTo)
                .or(() -> findings.stream().map(Findings::firstRegistered).filter(Objects::nonNull).min(Instant::compareTo)).orElseThrow();
        var morning = time.with(DAY_STARTS).toInstant();
        return (since.isAfter(morning) ? since : morning).isBefore(now.minus(SILENCE));
    }

    private Counts lastHour(Instant now) {
        var present = new Counts(now, count("stored"), count("quarantined"), count("missing"));
        history.addLast(present);
        // Leaves the newest one that is at least an hour old in front.
        while (history.stream().skip(1).findFirst().orElseThrow().at().compareTo(now.minus(WINDOW)) <= 0) {
            history.removeFirst();
        }
        var before = history.getFirst();
        return new Counts(now, present.stored() - before.stored(), present.quarantined() - before.quarantined(), present.missing() - before.missing());
    }

    private double count(String what) {
        return metrics.counter("utp.positions." + what).count();
    }

    private boolean reconciledSince(Instant moment) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM reconciliation WHERE succeeded_at >= ?)").param(Timestamp.from(moment))
                .query(Boolean.class).single();
    }

    /**
     * Caddy renews with a third of the time left, so half of that is late. A tracker certificate lasts so long that a
     * month is enough. Also true when the certificate cannot be read, because then nobody knows.
     */
    private boolean expiring(String address, Instant now) {
        try {
            var certificate = certificate(address);
            var start = certificate.getNotBefore().toInstant();
            var end = certificate.getNotAfter().toInstant();
            var sixth = Duration.between(start, end).dividedBy(6);
            return now.isAfter(end.minus(sixth.compareTo(LATEST_RENEWAL) < 0 ? sixth : LATEST_RENEWAL));
        } catch (Exception e) {
            log.warn("The certificate at {} could not be read: {}", address, e.getClass().getSimpleName());
            return true;
        }
    }

    private X509Certificate certificate(String address) throws Exception {
        var parts = address.split(":");
        var context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] {new AnyCertificate()}, null);
        try (var socket = (SSLSocket) context.getSocketFactory().createSocket()) {
            socket.connect(new InetSocketAddress(parts[0], Integer.parseInt(parts[1])), 5000);
            socket.setSoTimeout(5000);
            var parameters = socket.getSSLParameters();
            // Caddy chooses the certificate by this name.
            parameters.setServerNames(List.of(new SNIHostName(host)));
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            return (X509Certificate) socket.getSession().getPeerCertificates()[0];
        }
    }

    /** Only to read the dates, also of one that has expired. Nothing is sent over these connections. */
    private static class AnyCertificate implements X509TrustManager {

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
