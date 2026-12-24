package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.utp.geofencing.CrossingRecorded;
import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class CrossingAlertTests extends HttpTest {

    private static final double INSIDE = -25.900;
    private static final double OUTSIDE = -25.950;
    private static final ZoneId MAPUTO = ZoneId.of("Africa/Maputo");

    final JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @Test
    void bothSwitchesAreOffOnANewGeofence() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        geofence(admin, "Depósito", truck);
        assertThat(HttpTest.<Map<String, Object>>read(get(admin, "/geofences"), "$[0]")).containsEntry("alertOnEntry", false)
                .containsEntry("alertOnExit", false).containsEntry("activeHours", null);
        goOutAndBack(truck, clock.instant().minusSeconds(3600));
        assertThat(crossings(admin)).hasSize(2);
        assertThat(alerts(admin)).isEmpty();
    }

    @Test
    void everyCrossingInTheChosenDirectionRaisesItsOwnAlert() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, null);
        var firstNight = clock.instant().minus(Duration.ofHours(48));
        goOutAndBack(truck, firstNight);
        goOutAndBack(truck, firstNight.plus(Duration.ofHours(24)));

        assertThat(alerts(admin)).extracting(alert -> alert.get("type")).containsExactly("GEOFENCE_EXITED", "GEOFENCE_EXITED");
        assertThat(alerts(admin)).allSatisfy(alert -> assertThat(alert).containsEntry("entityId", truck.entityId())
                .containsEntry("endedAt", null).containsEntry("acknowledgedAt", null));
    }

    @Test
    void whereAnEntityWasBeforeItWasArchivedRaisesNoCrossingWhenItIsBack() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, true, true, null);
        report(truck, clock.instant().minusSeconds(7200), INSIDE, 32.6);
        post(admin, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk();
        post(admin, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk();
        assign(admin, truck.sourceId(), truck.entityId(), null).expectStatus().isCreated();
        for (int i = 0; i < 2; i++) {
            clock.advance(Duration.ofMinutes(1));
            report(truck, clock.instant(), OUTSIDE, 32.6);
        }
        assertThat(alerts(admin)).isEmpty();
        assertThat(crossings(admin)).isEmpty();

        // The geofence still watches it.
        for (int i = 0; i < 2; i++) {
            clock.advance(Duration.ofMinutes(1));
            report(truck, clock.instant(), INSIDE, 32.6);
        }
        assertThat(alerts(admin)).extracting(alert -> alert.get("type")).containsExactly("GEOFENCE_ENTERED");
    }

    @Test
    void processingTheSameCrossingTwiceRaisesOneAlert(@Autowired ApplicationEventPublisher events, @Autowired TransactionTemplate transaction) {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, true, true, null);
        var start = clock.instant().minusSeconds(3600);
        goOutAndBack(truck, start);
        goOutAndBack(truck, start);
        UUID crossing = UUID.fromString(read(get(admin, "/crossings"), "$.items[0].id"));
        transaction.executeWithoutResult(status -> events.publishEvent(new CrossingRecorded(admin.organizationId(), crossing)));

        assertThat(alerts(admin)).hasSize(2);
        assertThat(owner.sql("SELECT count(*) FROM event_publication").query(Integer.class).single()).isZero();
    }

    @Test
    void anAlertThatCouldNotBeRaisedIsRaisedLater() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, null);
        owner.sql("REVOKE INSERT ON alert FROM utp_app").update();
        try {
            goOutAndBack(truck, clock.instant().minusSeconds(3600));
        } finally {
            owner.sql("GRANT INSERT ON alert TO utp_app").update();
        }
        assertThat(crossings(admin)).hasSize(2);
        assertThat(alerts(admin)).isEmpty();

        clock.advance(Duration.ofMinutes(2));
        runJob("EventRetries.retry");
        assertThat(alerts(admin)).hasSize(1);
    }

    /** The open transaction stands for someone deleting the geofence while its alert is being raised. */
    @Test
    void aGeofenceCanBeDeletedWhileItsAlertIsBeingRaised(@Autowired JdbcClient jdbc, @Autowired TransactionTemplate transactions)
            throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, null);
        owner.sql("REVOKE INSERT ON alert FROM utp_app").update();
        try {
            goOutAndBack(truck, clock.instant().minusSeconds(3600));
        } finally {
            owner.sql("GRANT INSERT ON alert TO utp_app").update();
        }
        clock.advance(Duration.ofMinutes(2));
        var geofence = UUID.fromString(read(get(admin, "/geofences"), "$[0].id"));
        try (var thread = Executors.newSingleThreadExecutor()) {
            var retrying = Tenant.callAs(admin.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("SELECT id FROM geofence WHERE id = ? FOR UPDATE").param(geofence).query(UUID.class).single();
                var retry = thread.submit(() -> runJob("EventRetries.retry"));
                // Longer than PostgreSQL waits before it looks for a deadlock, so that it is this side that would find one.
                assertThatThrownBy(() -> retry.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                jdbc.sql("DELETE FROM geofence WHERE id = ?").param(geofence).update();
                return retry;
            }));
            retrying.get(10, TimeUnit.SECONDS);
        }
        assertThat(alerts(admin)).isEmpty();
    }

    @Test
    void activeHoursPastMidnightBelongToTheDayTheyStart() {
        var friday = List.of("FRIDAY");
        // Friday 20:00 to Saturday 06:00.
        assertThat(alertsWhenLeavingAt(DayOfWeek.FRIDAY, "19:59:59", friday, "20:00", "06:00")).isZero();
        assertThat(alertsWhenLeavingAt(DayOfWeek.FRIDAY, "20:00:00", friday, "20:00", "06:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.FRIDAY, "23:59:59", friday, "20:00", "06:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SATURDAY, "00:00:00", friday, "20:00", "06:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SATURDAY, "05:59:59", friday, "20:00", "06:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SATURDAY, "06:00:00", friday, "20:00", "06:00")).isZero();
        // The early hours of Friday belong to Thursday, and Saturday evening to Saturday.
        assertThat(alertsWhenLeavingAt(DayOfWeek.FRIDAY, "03:00:00", friday, "20:00", "06:00")).isZero();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SATURDAY, "21:00:00", friday, "20:00", "06:00")).isZero();
    }

    @Test
    void activeHoursWithinOneDay() {
        var weekend = List.of("SATURDAY", "SUNDAY");
        assertThat(alertsWhenLeavingAt(DayOfWeek.SUNDAY, "07:59:59", weekend, "08:00", "17:00")).isZero();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SUNDAY, "08:00:00", weekend, "08:00", "17:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SUNDAY, "16:59:59", weekend, "08:00", "17:00")).isOne();
        assertThat(alertsWhenLeavingAt(DayOfWeek.SUNDAY, "17:00:00", weekend, "08:00", "17:00")).isZero();
        assertThat(alertsWhenLeavingAt(DayOfWeek.MONDAY, "12:00:00", weekend, "08:00", "17:00")).isZero();
    }

    @Test
    void incompleteActiveHoursAreRejected() {
        var admin = newOrganization();
        for (var hours : List.of(Map.of("days", List.of(), "from", "08:00", "to", "17:00"),
                Map.of("days", List.of("MONDAY"), "from", "08:00"), Map.of("from", "08:00", "to", "17:00"))) {
            var body = geofenceBody("X", null);
            body.put("activeHours", hours);
            post(admin, "/geofences", body).expectStatus().isBadRequest();
        }
    }

    @Test
    void acknowledgingShowsWhoAndWhenAndNothingElse() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, null);
        var start = clock.instant().minus(Duration.ofHours(3));
        goOutAndBack(truck, start);
        var id = alerts(admin).getFirst().get("id");
        var operator = member(admin, "OPERATOR", true);

        post(operator, "/alerts/" + id + "/acknowledge", null).expectStatus().isNoContent();
        var acknowledged = alerts(admin).getFirst();
        assertThat(acknowledged).containsEntry("acknowledgedByName", "Test OPERATOR").containsEntry("endedAt", null);
        assertThat(acknowledged.get("acknowledgedAt")).isNotNull();
        clock.advance(Duration.ofMinutes(5));
        post(admin, "/alerts/" + id + "/acknowledge", null).expectStatus().isNoContent();
        assertThat(alerts(admin).getFirst()).isEqualTo(acknowledged);

        goOutAndBack(truck, start.plus(Duration.ofHours(1)));
        assertThat(alerts(admin)).hasSize(2).first().satisfies(alert -> assertThat(alert).containsEntry("acknowledgedAt", null));
        post(admin, "/alerts/" + id + "/resolve", null).expectStatus().isNotFound();
    }

    @Test
    void membersReachOnlyAlertsOfEntitiesTheyCanAccess() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, null);
        goOutAndBack(truck, clock.instant().minusSeconds(3600));
        var id = alerts(admin).getFirst().get("id");
        var limited = member(admin, "OPERATOR", false);

        assertThat(alerts(limited)).isEmpty();
        post(limited, "/alerts/" + id + "/acknowledge", null).expectStatus().isNotFound();
        get(member(admin, "VIEWER", true), "/alerts").expectStatus().isForbidden();
        post(newOrganization(), "/alerts/" + id + "/acknowledge", null).expectStatus().isNotFound();
    }

    private long alertsWhenLeavingAt(DayOfWeek day, String time, List<String> days, String from, String to) {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        watched(admin, truck, false, true, Map.of("days", days, "from", from, "to", to));
        var leaving = LocalDate.now(MAPUTO).minusDays(1).with(TemporalAdjusters.previous(day))
                .atTime(LocalTime.parse(time)).atZone(MAPUTO).toInstant();
        report(truck, leaving.minusSeconds(60), INSIDE, 32.6);
        report(truck, leaving, OUTSIDE, 32.6);
        report(truck, leaving.plusSeconds(1), OUTSIDE, 32.6);
        assertThat(crossings(admin)).containsExactly("EXITED " + leaving);
        return alerts(admin).size();
    }

    private void watched(Session admin, Tracked truck, boolean onEntry, boolean onExit, Map<String, ?> activeHours) {
        var body = geofenceBody("Depósito", truck);
        body.put("alertOnEntry", onEntry);
        body.put("alertOnExit", onExit);
        body.put("activeHours", activeHours);
        post(admin, "/geofences", body).expectStatus().isCreated();
    }

    private void goOutAndBack(Tracked truck, Instant start) {
        double[] latitudes = {INSIDE, OUTSIDE, OUTSIDE, INSIDE, INSIDE};
        for (int i = 0; i < latitudes.length; i++) {
            report(truck, start.plusSeconds(60L * i), latitudes[i], 32.6);
        }
    }
}
