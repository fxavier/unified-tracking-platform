package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** What UTP reports about itself in its log. The alarms in infrastructure/terraform/utp/monitoring.tf are made from it. */
class MonitoringTests extends HttpTest {

    private static final ZoneId MAPUTO = ZoneId.of("Africa/Maputo");
    private static final LocalTime NOON = LocalTime.of(12, 0);

    @TempDir
    static Path directory;
    static SSLServerSocket server;
    // The check remembers the last hour, so time must not go back from one test to the next.
    static Instant end = Instant.now();

    @DynamicPropertySource
    static void certificate(DynamicPropertyRegistry registry) {
        registry.add("utp.certificates", () -> {
            serveCertificate(0, Instant.now());
            return "localhost:" + server.getLocalPort();
        });
    }

    final JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    final ListAppender<ILoggingEvent> reports = new ListAppender<>();

    @BeforeEach
    void onlyWhatThisTestMakes() {
        owner.sql("TRUNCATE organization, event_publication, reconciliation CASCADE").update();
        logger().addAppender(reports);
        reports.start();
        clock.advance(Duration.between(clock.instant(), end.plus(Duration.ofDays(1))));
        moveTo(NOON);
        reconcile();
    }

    @AfterEach
    void stopListening() {
        end = clock.instant();
        logger().detachAppender(reports);
    }

    @Test
    void noPositionsForAQuarterOfAnHour() {
        assertThat(check()).as("no tracker is registered").containsEntry("noPositions", 0L);
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        assertThat(check()).as("just registered").containsEntry("noPositions", 0L);
        after(Duration.ofMinutes(16));
        assertThat(check()).as("never reported").containsEntry("noPositions", 1L);

        position(truck);
        assertThat(check()).containsEntry("noPositions", 0L).containsEntry("trackers", 1L);
        after(Duration.ofMinutes(14));
        assertThat(check()).containsEntry("noPositions", 0L);
        after(Duration.ofMinutes(2));
        // Registering another does not hide that all are silent.
        var other = trackedVehicle(newOrganization());
        assertThat(check()).containsEntry("noPositions", 1L);
        position(other);
        assertThat(check()).as("one of them is enough").containsEntry("noPositions", 0L);

        after(Duration.ofMinutes(16));
        assertThat(check()).containsEntry("noPositions", 1L);
        for (var tracked : List.of(truck, other)) {
            owner.sql("UPDATE tracking_source SET status = 'REVOKED' WHERE external_id = ?").param(tracked.imei()).update();
        }
        assertThat(check()).as("no tracker is left").containsEntry("noPositions", 0L);
    }

    @Test
    void silenceAtNightIsNormal() {
        var truck = trackedVehicle(newOrganization());
        position(truck);
        moveTo(LocalTime.of(17, 59));
        assertThat(check()).containsEntry("noPositions", 1L);
        moveTo(LocalTime.of(18, 1));
        assertThat(check()).containsEntry("noPositions", 0L);
        moveTo(LocalTime.of(5, 59));
        assertThat(check()).containsEntry("noPositions", 0L);
        // Vehicles need some time to start.
        moveTo(LocalTime.of(6, 14));
        assertThat(check()).containsEntry("noPositions", 0L);
        moveTo(LocalTime.of(6, 16));
        assertThat(check()).containsEntry("noPositions", 1L);
        position(truck);
        assertThat(check()).containsEntry("noPositions", 0L);
    }

    @Test
    void aSuspendedOrganizationCountsWhileItsPositionsAreRecorded() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        position(truck);
        suspend(admin, HttpMethod.POST);
        after(Duration.ofDays(1));
        assertThat(check()).containsEntry("noPositions", 1L);
        after(Duration.ofDays(30));
        assertThat(check()).containsEntry("noPositions", 0L);
        suspend(admin, HttpMethod.DELETE);
        assertThat(check()).as("just reactivated").containsEntry("noPositions", 0L);
        after(Duration.ofMinutes(16));
        assertThat(check()).containsEntry("noPositions", 1L);
    }

    @Test
    void positionsThatTraccarFailedToForward() {
        var truck = trackedVehicle(newOrganization());
        // A tracker's new owner does not get what it sent before.
        after(Duration.ofMinutes(10));
        positions(truck, 100);
        assertThat(check()).containsEntry("missingPositions", 0L);
        // Traccar may still be trying to deliver this one.
        missing(truck, Duration.ofMinutes(1));
        missing(truck, Duration.ofMinutes(4));
        reconcile();
        assertThat(check()).containsEntry("missingPositions", 0L).containsEntry("missing", 1L).containsEntry("stored", 102L);
        missing(truck, Duration.ofMinutes(5));
        reconcile();
        assertThat(check()).containsEntry("missingPositions", 1L);
        after(Duration.ofMinutes(61));
        reconcile();
        assertThat(check()).containsEntry("missingPositions", 0L).containsEntry("missing", 0L);
    }

    /** Traccar forwarded it at once. Only the assignment was missing. */
    @Test
    void aPositionThatWaitedInQuarantineWasNotMissing() {
        var admin = newOrganization();
        var imei = imei();
        String source = read(post(admin, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        after(Duration.ofMinutes(10));
        var at = now().minus(Duration.ofMinutes(5));
        report(imei, at, -25.95, 32.6, Map.of()).expectStatus().isNoContent();
        TRACCAR.received(imei, at, at, -25.95, 32.6);
        assertThat(check()).containsEntry("quarantined", 1L);
        assign(admin, source, vehicle(admin, "AAA-1"), at.minusSeconds(60).toString()).expectStatus().isCreated();
        reconcile();
        assertThat(check()).containsEntry("stored", 1L).containsEntry("missing", 0L).containsEntry("missingPositions", 0L);
    }

    @Test
    void whetherPositionsAreMissingIsUnknownWithoutReconciliation() {
        TRACCAR.down = true;
        after(Duration.ofMinutes(59));
        reconcile();
        assertThat(check()).containsEntry("missingPositions", 0L);
        after(Duration.ofMinutes(2));
        assertThat(check()).containsEntry("missingPositions", 1L);
        TRACCAR.down = false;
        reconcile();
        assertThat(check()).containsEntry("missingPositions", 0L);
    }

    @Test
    void positionsInQuarantine() {
        var truck = trackedVehicle(newOrganization());
        positions(truck, 99);
        // Says that the vehicle is under a roof, and nothing about a mapping or a clock.
        for (int i = 0; i < 5; i++) {
            report(truck.imei(), now().minusSeconds(i), -25.9, 32.6, Map.of("valid", false)).expectStatus().isNoContent();
        }
        ahead(truck, 1);
        assertThat(check()).containsEntry("quarantine", 0L).containsEntry("quarantined", 1L);
        ahead(truck, 2);
        // Delivered again, it is still the same one.
        assertThat(check()).containsEntry("quarantine", 1L).containsEntry("quarantined", 2L);
        after(Duration.ofMinutes(61));
        assertThat(check()).containsEntry("quarantine", 0L).containsEntry("quarantined", 0L);
    }

    @Test
    void eventsThatNobodyHandled() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        owner.sql("CREATE FUNCTION refuse() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'on purpose'; END $$").update();
        owner.sql("CREATE TRIGGER refuse BEFORE INSERT ON alert FOR EACH ROW EXECUTE FUNCTION refuse()").update();
        try {
            lowBattery(truck);
            after(Duration.ofMinutes(9));
            runJob("EventRetries.retry");
            assertThat(check()).containsEntry("stuckEvents", 0L);
            after(Duration.ofMinutes(2));
            runJob("EventRetries.retry");
            assertThat(check()).containsEntry("stuckEvents", 1L);
        } finally {
            owner.sql("DROP TRIGGER refuse ON alert").update();
            owner.sql("DROP FUNCTION refuse").update();
        }
        after(Duration.ofMinutes(2));
        runJob("EventRetries.retry");
        assertThat(alerts(admin)).hasSize(1);
        assertThat(check()).containsEntry("stuckEvents", 0L);
    }

    @Test
    void aMissedRetentionRun() {
        newOrganization();
        suspend(newOrganization(), HttpMethod.POST);
        after(Duration.ofHours(25));
        assertThat(check()).containsEntry("retentionMissed", 0L);
        after(Duration.ofHours(2));
        assertThat(check()).containsEntry("retentionMissed", 2L);
        runJob("RetentionJob.run");
        assertThat(check()).containsEntry("retentionMissed", 0L);
    }

    @Test
    void alertEmailsThatCannotBeDelivered() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var address = identities.people.get(admin.userId()).email();
        mailbox.refused.add(address);
        lowBattery(truck);
        sendEmails();
        after(Duration.ofMinutes(9));
        assertThat(check()).containsEntry("alertEmailsUnsent", 0L);
        after(Duration.ofMinutes(2));
        assertThat(check()).containsEntry("alertEmailsUnsent", 1L);

        suspend(admin, HttpMethod.POST);
        assertThat(check()).as("nothing is sent during a suspension").containsEntry("alertEmailsUnsent", 0L);
        after(Duration.ofHours(1));
        suspend(admin, HttpMethod.DELETE);
        assertThat(check()).as("sending has only just started again").containsEntry("alertEmailsUnsent", 0L);
        after(Duration.ofMinutes(11));
        sendEmails();
        assertThat(check()).containsEntry("alertEmailsUnsent", 1L);

        mailbox.refused.clear();
        after(Duration.ofMinutes(6));
        sendEmails();
        assertThat(mailbox.to(address)).hasSize(1);
        assertThat(check()).containsEntry("alertEmailsUnsent", 0L);
    }

    @Test
    void anAlertTooOldToSendIsNoLongerWaiting() {
        var admin = newOrganization();
        lowBattery(trackedVehicle(admin));
        after(Duration.ofHours(23));
        assertThat(check()).containsEntry("alertEmailsUnsent", 1L);
        after(Duration.ofHours(2));
        assertThat(check()).containsEntry("alertEmailsUnsent", 0L);
    }

    @Test
    void aCertificateCloseToExpiry() throws IOException {
        var port = server.getLocalPort();
        server.close();
        serveCertificate(port, clock.instant());
        assertThat(check()).containsEntry("certificateExpiring", 0L);
        // Caddy renews 30 days before the end of these 90, so then it is not yet late.
        after(Duration.ofDays(74));
        assertThat(check()).containsEntry("certificateExpiring", 0L);
        after(Duration.ofDays(2));
        assertThat(check()).containsEntry("certificateExpiring", 1L);

        server.close();
        serveCertificate(port, clock.instant());
        assertThat(check()).containsEntry("certificateExpiring", 0L);
        server.close();
        assertThat(check()).as("cannot be read").containsEntry("certificateExpiring", 1L);
        serveCertificate(port, clock.instant());
    }

    @Test
    void theDisk() {
        assertThat((Long) check().get("diskFreePercent")).isBetween(1L, 100L);
    }

    /** Nobody would notice a check that stopped looking and still said that all is well. */
    @Test
    void whatCouldNotBeCheckedIsNotReported() {
        newOrganization();
        owner.sql("ALTER TABLE retention_run RENAME TO hidden").update();
        try {
            runJob("Monitoring.report");
        } finally {
            owner.sql("ALTER TABLE hidden RENAME TO retention_run").update();
        }
        assertThat(reported()).isEmpty();
        assertThat(check()).isNotEmpty();
    }

    /** Runs the check and returns the numbers it reported, which are all that it reports. */
    private Map<String, Object> check() {
        reports.list.clear();
        runJob("Monitoring.report");
        var reported = reported();
        assertThat(reported).hasSize(1);
        return reported.getFirst().getKeyValuePairs().stream()
                .collect(Collectors.toMap(pair -> pair.key, pair -> ((Number) pair.value).longValue()));
    }

    private List<ILoggingEvent> reported() {
        return reports.list.stream().filter(line -> line.getKeyValuePairs() != null).toList();
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger("com.utp.Monitoring");
    }

    @Test
    void removalsThatWouldNotSurviveTheDatabase() throws IOException {
        var copied = REMOVALS.resolve("copied");
        var admin = newOrganization();
        assertThat(check()).containsEntry("removalsUnsafe", 0L);
        try (var files = Files.list(REMOVALS)) {
            for (var file : files.filter(file -> file.toString().contains(admin.organizationId().toString())).toList()) {
                Files.delete(file);
            }
        }
        assertThat(check()).as("still being written").containsEntry("removalsUnsafe", 0L);
        after(Duration.ofMinutes(11));
        assertThat(check()).as("not in the list").containsEntry("removalsUnsafe", 1L);
        runJob("RestoredDatabase.completeList");
        assertThat(check()).containsEntry("removalsUnsafe", 0L);

        try {
            Files.createFile(copied);
            Files.setLastModifiedTime(copied, FileTime.from(clock.instant()));
            assertThat(check()).as("just copied").containsEntry("removalsUnsafe", 0L);
            after(Duration.ofMinutes(11));
            assertThat(check()).as("no longer copied").containsEntry("removalsUnsafe", 1L);
        } finally {
            Files.delete(copied);
        }
    }

    private void after(Duration time) {
        clock.advance(time);
    }

    /** To the next time that it is this late in Mozambique. */
    private void moveTo(LocalTime time) {
        var now = clock.instant().atZone(MAPUTO);
        var target = now.with(time);
        clock.advance(Duration.between(now, target.isBefore(now) ? target.plusDays(1) : target));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private void position(Tracked truck) {
        positions(truck, 1);
    }

    private void positions(Tracked truck, int count) {
        var now = now();
        for (int i = 0; i < count; i++) {
            report(truck, now.minusSeconds(i), -25.9, 32.6);
        }
    }

    /** Traccar received it this long ago and has not forwarded it. */
    private void missing(Tracked truck, Duration ago) {
        var at = now().minus(ago);
        TRACCAR.received(truck.imei(), at, at, -25.95, 32.6);
    }

    /** From a tracker whose clock is hours ahead. */
    private void ahead(Tracked truck, int hours) {
        for (int delivery = 0; delivery < 2; delivery++) {
            report(truck, now().truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1 + hours)), -25.9, 32.6);
        }
    }

    private void lowBattery(Tracked truck) {
        report(truck.imei(), now(), -25.9, 32.6, Map.of("attributes", Map.of("batteryLevel", 5))).expectStatus().isNoContent();
    }

    private void suspend(Session session, HttpMethod method) {
        asPlatformAdministrator(method, "/platform/organizations/" + session.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
    }

    private void reconcile() {
        runJob("TraccarSync.reconcile");
    }

    private void sendEmails() {
        runJob("AlertEmails.send");
    }

    /** Valid for 90 days, like Caddy's. */
    private static void serveCertificate(int port, Instant start) {
        try {
            var file = Files.createTempDirectory(directory, "certificate").resolve("certificate.p12");
            var made = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair",
                    "-keyalg", "EC", "-dname", "CN=localhost", "-validity", "90", "-storetype", "PKCS12", "-storepass", "secret",
                    "-startdate", DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(start),
                    "-keystore", file.toString()).inheritIO().start();
            assertThat(made.waitFor()).isZero();
            var store = KeyStore.getInstance(file.toFile(), "secret".toCharArray());
            var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store, "secret".toCharArray());
            var context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), null, null);
            var listening = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(port, 50, InetAddress.getLoopbackAddress());
            server = listening;
            Thread.startVirtualThread(() -> {
                while (!listening.isClosed()) {
                    try (var client = (SSLSocket) listening.accept()) {
                        client.startHandshake();
                    } catch (IOException e) {
                        // The next one, or closed.
                    }
                }
            });
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
