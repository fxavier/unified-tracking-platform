package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class SuspensionTests extends HttpTest {

    @Test
    void membersAreToldWhyTheyAreRefusedUntilTheOrganizationIsReactivated() {
        var admin = newOrganization();
        var viewer = member(admin, "VIEWER", true);
        var other = newOrganization();
        suspend(admin);
        suspend(admin);

        for (var member : List.of(admin, viewer)) {
            get(member, "/entities").expectStatus().isForbidden().expectBody()
                    .jsonPath("$.detail").value(String.class, detail -> assertThat(detail).contains("suspended", "payment"));
        }
        assertThat(HttpTest.<String>read(get(admin, "/me").expectStatus().isOk(), "$.organizations[0].status")).isEqualTo("SUSPENDED");
        get(other, "/entities").expectStatus().isOk();

        reactivate(admin);
        get(viewer, "/entities").expectStatus().isOk();
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.staffName == 'Test Person')].action"))
                .containsExactly("ORGANIZATION_REACTIVATED", "ORGANIZATION_SUSPENDED", "ORGANIZATION_CREATED");
    }

    @Test
    void onlyPlatformAdministratorsSuspend() {
        var admin = newOrganization();
        var path = "/platform/organizations/" + admin.organizationId();
        post(admin, path + "/suspension", null).expectStatus().isForbidden();
        send(admin, HttpMethod.DELETE, path + "/suspension", null).expectStatus().isForbidden();
        post(admin, path + "/erasures", Map.of("entity", "x")).expectStatus().isForbidden();
        post(admin, path + "/exports", Map.of("entity", "x", "kind", "TRIPS", "from", now().toString(), "to", now().toString())).expectStatus().isForbidden();
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + UUID.randomUUID() + "/suspension", null)
                .expectStatus().isNotFound();
    }

    @Test
    void positionsAreRecordedThroughDay30AndNeverAfterwards() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var start = now();
        suspend(admin);

        clock.advance(Duration.ofDays(30).minusMinutes(10));
        var lastDay = now();
        report(truck, lastDay, -25.9, 32.6);
        clock.advance(Duration.ofMinutes(10));
        var day31 = now();
        report(truck, day31, -25.9, 32.7);
        // Not even one recorded earlier, nor in quarantine.
        report(truck, lastDay.plusSeconds(60), -25.9, 32.7);
        report(truck.imei(), day31, -25.9, 32.7, Map.of("valid", false)).expectStatus().isNoContent();

        clock.advance(Duration.ofDays(2));
        reactivate(admin);
        clock.advance(Duration.ofMinutes(1));
        // Trackers and Traccar may still hold what was recorded meanwhile.
        report(truck, day31.plus(Duration.ofDays(1)), -25.9, 32.7);
        var afterwards = now();
        report(truck, afterwards, -25.9, 32.8);

        assertThat(HttpTest.<List<String>>read(history(admin, truck.entityId(), lastDay.minusSeconds(60), afterwards.plusSeconds(60), "OPERATIONS"),
                "$[*].recordedAt")).containsExactly(lastDay.toString(), afterwards.toString());
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/quarantine"), "$")).isEmpty();
        assertThat(start).isBefore(lastDay);
    }

    @Test
    void whatIsReportedWhileRecordingIsStoppedDoesNotCountAsAReport() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var place = now();
        report(truck, place, -25.9, 32.6);
        var before = lastReportedAt(admin);
        suspend(admin);
        clock.advance(Duration.ofDays(31));
        var stopped = now();
        report(truck, place, -25.9, 32.6);
        reactivate(admin);
        // Traccar tries again.
        report(truck.imei(), place, -25.9, 32.6, Map.of("serverTime", stopped.toString())).expectStatus().isNoContent();
        assertThat(lastReportedAt(admin)).isEqualTo(before);

        clock.advance(Duration.ofMinutes(1));
        report(truck, place, -25.9, 32.6);
        assertThat(lastReportedAt(admin)).isNotEqualTo(before);
    }

    private String lastReportedAt(Session session) {
        return read(asPlatformAdministrator(HttpMethod.GET, "/platform/organizations/" + session.organizationId() + "/trackers", null),
                "$[0].lastReportedAt");
    }

    @Test
    void nothingThatHappensDuringASuspensionRaisesAnAlertThenOrLater() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fence = geofenceBody("Armazém", truck);
        fence.put("alertOnExit", true);
        fence.put("alertOnEntry", true);
        post(admin, "/geofences", fence).expectStatus().isCreated();
        battery(truck, now().minusSeconds(60), 5, 32.6);
        assertThat(alerts(admin)).hasSize(1);
        suspend(admin);

        clock.advance(Duration.ofMinutes(10));
        var during = now();
        battery(truck, during, 80, 32.9);
        battery(truck, during.plusSeconds(1), 5, 32.9);
        runJob("AlertEmails.send");
        clock.advance(Duration.ofDays(3));
        runJob("ConditionMonitor.checkForSilence");
        reactivate(admin);
        runJob("ConditionMonitor.checkForSilence");
        // Recorded during the suspension, but delivered afterwards.
        battery(truck, during.plusSeconds(60), 80, 32.6);
        battery(truck, during.plusSeconds(120), 5, 32.6);
        runJob("AlertEmails.send");

        assertThat(alerts(admin)).singleElement().satisfies(alert -> {
            assertThat(alert.get("type")).isEqualTo("LOW_BATTERY");
            // It began before the suspension, and members see that it is over.
            assertThat(alert.get("endedAt")).isEqualTo(during.toString());
        });
        assertThat(crossings(admin)).hasSize(2);
        assertThat(inbox(admin)).isEmpty();

        // What happens from now on counts again, silence included.
        clock.advance(Duration.ofHours(25));
        runJob("ConditionMonitor.checkForSilence");
        runJob("AlertEmails.send");
        assertThat(alerts(admin)).extracting(alert -> alert.get("type")).containsExactly("OFFLINE", "LOW_BATTERY");
        assertThat(inbox(admin)).hasSize(1);
    }

    @Test
    void staffCanExportWithoutSeeingTheContent() {
        var admin = newOrganization();
        var truck = track(admin, vehicle(admin, "MZ-1"));
        var at = now().minusSeconds(600);
        report(truck, at, -25.91, 32.61);
        var request = Map.of("entity", "mz-1", "kind", "HISTORY", "from", at.minusSeconds(60).toString(), "to", now().toString());
        platform(admin, "/exports", request).expectStatus().isEqualTo(409);
        suspend(admin);

        platform(admin, "/exports", request).expectStatus().isNoContent().expectBody().isEmpty();
        platform(admin, "/exports", Map.of("entity", "MZ-2", "kind", "HISTORY", "from", at.toString(), "to", now().toString()))
                .expectStatus().isNotFound();

        var text = inbox(admin).getFirst().getText();
        assertThat(text).contains("Vehicle MZ-1").doesNotContain("25.91").doesNotContain("25,91");
        var link = text.replaceAll("(?s).*http://localhost:8080(\\S+).*", "$1");
        clock.advance(Duration.ofHours(23));
        http.get().uri(link).exchange().expectStatus().isOk().expectBody(String.class).value(csv -> assertThat(csv).contains("-25,91"));
        clock.advance(Duration.ofHours(1));
        http.get().uri(link).exchange().expectStatus().isNotFound();

        reactivate(admin);
        assertThat(HttpTest.<List<Map<String, Object>>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'HISTORY_EXPORTED')]"))
                .singleElement().satisfies(event -> assertThat(event).containsEntry("staffName", "Test Person")
                        .containsEntry("purpose", "PRIVACY_REQUEST").containsEntry("entityId", truck.entityId()));
    }

    @Test
    void anExportThatCannotBeDeliveredIsNotKeptOrRecorded() {
        var admin = newOrganization();
        vehicle(admin, "MZ-3");
        suspend(admin);
        mailbox.refused.add(identities.people.get(admin.userId()).email());
        platform(admin, "/exports", Map.of("entity", "MZ-3", "kind", "TRIPS", "from", now().minusSeconds(60).toString(), "to", now().toString()))
                .expectStatus().is5xxServerError();
        reactivate(admin);
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[*].action")).doesNotContain("TRIPS_EXPORTED");
    }

    /** Spring then logs the first failure itself, with everything it says. Every test fails if an address is logged. */
    @Test
    void anExportThatCannotBeDeliveredOrUndoneNamesNobodyInTheLog() {
        var admin = newOrganization();
        vehicle(admin, "MZ-5");
        suspend(admin);
        mailbox.refused.add(identities.people.get(admin.userId()).email());
        var owner = JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        // The export's transaction loses its connection, so it cannot be rolled back.
        mailbox.beforeRefusal = () -> owner.sql("""
                SELECT pg_terminate_backend(pid, 5000) FROM pg_stat_activity
                WHERE datname = current_database() AND usename = 'utp_app' AND state = 'idle in transaction'
                """).query(Boolean.class).list();
        var log = new ListAppender<ILoggingEvent>();
        log.start();
        var spring = (Logger) LoggerFactory.getLogger(TransactionTemplate.class);
        spring.addAppender(log);
        try {
            platform(admin, "/exports", Map.of("entity", "MZ-5", "kind", "TRIPS", "from", now().minusSeconds(60).toString(), "to", now().toString()))
                    .expectStatus().is5xxServerError();
        } finally {
            spring.detachAppender(log);
            mailbox.beforeRefusal = () -> { };
        }
        assertThat(log.list).extracting(line -> line.getThrowableProxy().getMessage())
                .containsExactly("The export was not sent: MailSendException");
    }

    @Test
    void staffCanEraseForASuspendedOrganizationOnly() {
        var admin = newOrganization();
        var truck = track(admin, vehicle(admin, "MZ-4"));
        report(truck, now().minusSeconds(600), -25.9, 32.6);
        platform(admin, "/erasures", Map.of("entity", "MZ-4")).expectStatus().isEqualTo(409);
        suspend(admin);
        platform(admin, "/erasures", Map.of("entity", "Vehicle MZ-4")).expectStatus().isAccepted();
        reactivate(admin);

        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/latest"), "$.positions")).isEmpty();
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'DATA_ERASED')].staffName"))
                .containsExactly("Test Person");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private void battery(Tracked truck, Instant at, int percentage, double longitude) {
        report(truck.imei(), at, -25.9, longitude, Map.of("attributes", Map.of("batteryLevel", percentage))).expectStatus().isNoContent();
    }

    private void suspend(Session session) {
        platform(session, "/suspension", null).expectStatus().isNoContent();
    }

    private void reactivate(Session session) {
        asPlatformAdministrator(HttpMethod.DELETE, "/platform/organizations/" + session.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
    }

    private RestTestClient.ResponseSpec platform(Session session, String path, Object body) {
        return asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + session.organizationId() + path, body);
    }

    private List<SimpleMailMessage> inbox(Session session) {
        return mailbox.to(identities.people.get(session.userId()).email());
    }
}
