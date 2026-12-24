package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

class ConditionAlertTests extends HttpTest {

    @Test
    void silenceIsAllowedForTwoHoursWithTheIgnitionOnAndADayOtherwise() {
        var admin = newOrganization();
        var driving = trackedVehicle(admin);
        var parked = trackedVehicle(admin);
        var unknown = trackedVehicle(admin);
        neverReported(admin);
        report(driving, now(), Map.of("ignition", true));
        report(parked, now(), Map.of("ignition", false));
        report(unknown, now(), Map.of());

        silence(Duration.ofMinutes(119));
        assertThat(alerts(admin)).isEmpty();
        silence(Duration.ofMinutes(2));
        assertThat(alerts(admin)).extracting(alert -> alert.get("entityId")).containsExactly(driving.entityId());
        silence(Duration.ofMinutes(1316));
        assertThat(alerts(admin)).hasSize(1);
        silence(Duration.ofMinutes(4));
        assertThat(alerts(admin)).hasSize(3).extracting(alert -> alert.get("type")).containsOnly("OFFLINE");
    }

    @Test
    void aManagerCanSetADifferentThresholdForOneEntity() {
        var admin = newOrganization();
        var impatient = trackedVehicle(admin);
        var patient = trackedVehicle(admin);
        allowSilence(admin, impatient, 10);
        allowSilence(admin, patient, 600);
        report(impatient, now(), Map.of("ignition", false));
        report(patient, now(), Map.of("ignition", true));

        silence(Duration.ofMinutes(11));
        assertThat(alerts(admin)).extracting(alert -> alert.get("entityId")).containsExactly(impatient.entityId());
        silence(Duration.ofMinutes(580));
        assertThat(alerts(admin)).hasSize(1);
        silence(Duration.ofMinutes(10));
        assertThat(alerts(admin)).hasSize(2);
        details(admin, patient, Map.of("offlineAfterMinutes", 4)).expectStatus().isBadRequest();
    }

    @Test
    void theAlertEndsWhenAnyPositionArrivesAndSilenceRaisesANewOne() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var lastHeard = now();
        report(truck, lastHeard, Map.of("ignition", true));
        silence(Duration.ofHours(3));
        var first = alerts(admin).getFirst();
        assertThat(Instant.parse((String) first.get("occurredAt"))).isBetween(lastHeard.plus(Duration.ofHours(2)), lastHeard.plusSeconds(7210));
        post(admin, "/alerts/" + first.get("id") + "/acknowledge", null).expectStatus().isNoContent();
        assertThat(alerts(admin).getFirst().get("endedAt")).as("acknowledging does not resolve it").isNull();

        // Recorded before the last one, so it is late, but the tracker is talking again.
        report(truck, lastHeard.minusSeconds(60), Map.of("ignition", true));
        assertThat(Instant.parse((String) alerts(admin).getFirst().get("endedAt"))).isBetween(now().minusSeconds(10), now());

        silence(Duration.ofHours(3));
        assertThat(alerts(admin)).hasSize(2).first().satisfies(alert ->
                assertThat(alert).containsEntry("endedAt", null).containsEntry("acknowledgedAt", null));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTrackerThatReportsWithoutAFixIsNotOffline(boolean valid) {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fix = now().truncatedTo(ChronoUnit.SECONDS);
        report(truck, fix, Map.of("ignition", true));
        for (int i = 0; i < 3; i++) {
            silence(Duration.ofMinutes(100));
            assertThat(alerts(admin)).isEmpty();
            repeat(truck, fix, valid);
        }
        var lastReport = now();
        silence(Duration.ofMinutes(119));
        assertThat(alerts(admin)).isEmpty();
        silence(Duration.ofMinutes(2));
        assertThat(alerts(admin)).singleElement().satisfies(alert ->
                assertThat(Instant.parse((String) alert.get("occurredAt"))).isBetween(lastReport.plusSeconds(7190), lastReport.plusSeconds(7210)));

        repeat(truck, fix, valid);
        assertThat(Instant.parse((String) alerts(admin).getFirst().get("endedAt"))).isBetween(now().minusSeconds(10), now());
        assertThat(HttpTest.<List<Map<String, Object>>>read(get(admin, "/tracking/latest"), "$.positions")).singleElement().satisfies(position -> {
            assertThat(Instant.parse((String) position.get("recordedAt"))).as("the place stays as old as it is").isEqualTo(fix);
            assertThat(Instant.parse((String) position.get("lastReportedAt"))).isBetween(now().minusSeconds(10), now());
        });
        assertThat(HttpTest.<List<?>>read(history(admin, truck.entityId(), fix.minusSeconds(60), now(), "OPERATIONS"), "$")).hasSize(1);
    }

    @Test
    void aReportWithoutAFixCountsForWhateverCarriesTheTrackerNow() {
        var admin = newOrganization();
        var before = trackedVehicle(admin);
        var after = trackedVehicle(admin);
        var fix = now();
        report(before, fix, Map.of("ignition", true));
        report(after, fix, Map.of("ignition", true));
        // The tracker of one vehicle moves to the other, inside a garage.
        clock.advance(Duration.ofMinutes(10));
        for (var tracker : List.of(before, after)) {
            var assignments = "/sources/" + tracker.sourceId() + "/assignments";
            post(admin, assignments + "/" + read(get(admin, assignments), "$[0].id") + "/end", Map.of("to", now().toString()))
                    .expectStatus().isNoContent();
        }
        assign(admin, before.sourceId(), after.entityId(), now().toString()).expectStatus().isCreated();
        silence(Duration.ofMinutes(100));
        repeat(before, fix, true);
        silence(Duration.ofMinutes(100));
        assertThat(alerts(admin)).isEmpty();
        silence(Duration.ofMinutes(21));
        assertThat(alerts(admin)).extracting(alert -> alert.get("entityId")).containsExactly(after.entityId());
    }

    @Test
    void aReportThatWasDelayedOnItsWayEndsTheAlertIfItWasInTime() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fix = now();
        report(truck, fix, Map.of("ignition", true));
        silence(Duration.ofMinutes(121));
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNull());
        report(truck.imei(), fix, -25.9, 32.6, Map.of("serverTime", fix.plus(Duration.ofMinutes(119)).toString())).expectStatus().isNoContent();
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNotNull());
        silence(Duration.ofMinutes(117));
        assertThat(alerts(admin)).hasSize(1);
        silence(Duration.ofMinutes(2));
        assertThat(alerts(admin)).hasSize(2);
    }

    @Test
    void delayedReportsThatArriveOneByOneEndTheAlertOnceTheSilenceIsShortEnough() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fix = now();
        report(truck, fix, Map.of("ignition", true));
        silence(Duration.ofMinutes(131));
        delayed(truck, fix, fix.plus(Duration.ofMinutes(10)), true);
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).as("silent for 121 minutes").isNull());
        clock.advance(Duration.ofMinutes(4));
        delayed(truck, fix, fix.plus(Duration.ofMinutes(20)), true);
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).as("silent for 115").isNotNull());
    }

    @Test
    void aDelayedReportThatTheIgnitionIsOffAllowsTheLongerSilence() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fix = now();
        report(truck, fix, Map.of("ignition", true));
        silence(Duration.ofMinutes(200));
        assertThat(alerts(admin)).hasSize(1);
        delayed(truck, fix.plusSeconds(60), fix.plusSeconds(60), false);
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNotNull());
    }

    @Test
    void aMissedReportDoesNotRaiseASecondAlertWhenTheSilenceCountsFromTheAssignment() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fix = now();
        report(truck, fix, Map.of("ignition", true));
        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        clock.advance(Duration.ofHours(5));
        var assigned = now();
        var imei = imei();
        String other = read(post(admin, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        assign(admin, other, truck.entityId(), assigned.toString()).expectStatus().isCreated();
        silence(Duration.ofMinutes(180));
        assertThat(alerts(admin)).hasSize(1);
        delayed(new Tracked(truck.entityId(), other, imei), fix, assigned.plus(Duration.ofMinutes(10)), true);
        runJob("ConditionMonitor.checkForSilence");
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNull());
    }

    /** Traccar received it at the given time, but UTP only now. */
    private void delayed(Tracked truck, Instant fix, Instant received, boolean ignition) {
        report(truck.imei(), fix, -25.9, 32.6, Map.of("serverTime", received.toString(), "attributes", Map.of("ignition", ignition)))
                .expectStatus().isNoContent();
    }

    /** Traccar 6.16 sends the last known place and time again when the tracker does not know where it is. See TraccarTests. */
    private void repeat(Tracked truck, Instant fix, boolean valid) {
        report(truck.imei(), fix, -25.9, 32.6, Map.of("valid", valid, "attributes", Map.of("ignition", true))).expectStatus().isNoContent();
    }

    @Test
    void checkingTwiceAtOnceRaisesOneAlert() throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now(), Map.of("ignition", true));
        clock.advance(Duration.ofHours(3));
        try (var threads = Executors.newFixedThreadPool(4)) {
            for (var check : IntStream.range(0, 4).mapToObj(i -> threads.submit(() -> runJob("ConditionMonitor.checkForSilence"))).toList()) {
                check.get();
            }
        }
        assertThat(alerts(admin)).hasSize(1);
    }

    @Test
    void anEntityWithoutATrackerIsNotOffline() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now(), Map.of("ignition", true));
        silence(Duration.ofHours(3));
        assertThat(alerts(admin).getFirst().get("endedAt")).isNull();

        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().is2xxSuccessful();
        silence(Duration.ofMinutes(1));
        assertThat(alerts(admin)).hasSize(1).first().satisfies(alert -> assertThat(alert.get("endedAt")).isNotNull());
        // The silence of a new tracker counts from when it was put on.
        assign(admin, tracker(admin), truck.entityId(), now().toString()).expectStatus().isCreated();
        silence(Duration.ofHours(1));
        assertThat(alerts(admin)).hasSize(1);
        silence(Duration.ofHours(2));
        assertThat(alerts(admin)).hasSize(2);
    }

    @Test
    void overspeedNeedsTwoPositionsInARowToStartAndToEnd() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        details(admin, truck, Map.of("speedLimitKmh", 100)).expectStatus().isOk();

        assertThat(speeds(admin, truck, 0, 120, 90, 120, 100, 99)).as("never twice in a row").isEmpty();
        assertThat(speeds(admin, truck, 10, 101, 102)).containsExactly("OVERSPEED " + minute(10) + " null");
        assertThat(speeds(admin, truck, 20, 90, 130, 100, 120)).as("hovering changes nothing").hasSize(1);
        assertThat(speeds(admin, truck, 30, 90, 90)).containsExactly("OVERSPEED " + minute(10) + " " + minute(30));
        assertThat(speeds(admin, truck, 40, 130, 130, 130, 130)).hasSize(2);
        // Without a limit there is nothing left to exceed.
        details(admin, truck, Map.of()).expectStatus().isOk();
        assertThat(speeds(admin, truck, 50, 130)).first().isEqualTo("OVERSPEED " + minute(40) + " " + minute(50));
        assertThat(speeds(admin, truck, 51, 150, 150)).hasSize(2);
    }

    @Test
    void whatWasSeenBeforeALimitWasRemovedDoesNotCountTowardsTheNext() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        details(admin, truck, Map.of("speedLimitKmh", 100)).expectStatus().isOk();
        speeds(admin, truck, 0, 130);
        details(admin, truck, Map.of()).expectStatus().isOk();
        speeds(admin, truck, 1, 130);
        details(admin, truck, Map.of("speedLimitKmh", 100)).expectStatus().isOk();

        assertThat(speeds(admin, truck, 2, 130)).isEmpty();
        assertThat(speeds(admin, truck, 3, 130)).containsExactly("OVERSPEED " + minute(2) + " null");
    }

    @Test
    void lowBatteryStartsAt20PercentAndEndsAt30() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        assertThat(batteries(admin, truck, 0, 80, 21)).isEmpty();
        assertThat(batteries(admin, truck, 10, 20)).containsExactly("LOW_BATTERY " + minute(10) + " null");
        assertThat(batteries(admin, truck, 20, 25, 19, 29, 20)).hasSize(1).first().asString().endsWith("null");
        assertThat(batteries(admin, truck, 30, 30)).containsExactly("LOW_BATTERY " + minute(10) + " " + minute(30));
        assertThat(batteries(admin, truck, 40, 29, 21)).hasSize(1);
        assertThat(batteries(admin, truck, 50, 5)).hasSize(2);
    }

    @Test
    void bringingAnEntityBackEndsWhatItsPreviousTrackerLeftOpenAndRaisesNothing() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        details(admin, truck, Map.of("speedLimitKmh", 100)).expectStatus().isOk();
        batteries(admin, truck, 0, 5);
        // One position over the limit, which needs a second to be believed.
        assertThat(speeds(admin, truck, 1, 130)).containsExactly("LOW_BATTERY " + minute(0) + " null");
        archive(admin, truck, "archive");
        silence(Duration.ofDays(30));

        archive(admin, truck, "unarchive");
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNotNull());
        silence(Duration.ofDays(2));
        assertThat(alerts(admin)).as("silent, but without a tracker").hasSize(1);

        var next = new Tracked(truck.entityId(), tracker(admin), null);
        assign(admin, next.sourceId(), truck.entityId(), null).expectStatus().isCreated();
        silence(Duration.ofMinutes(1));
        assertThat(alerts(admin)).as("its new tracker has only just been put on").hasSize(1);
        String imei = read(get(admin, "/sources"), "$[?(@.id == '" + next.sourceId() + "')].externalId").toString().replaceAll("[^0-9]", "");
        for (var speed : List.of(130, 90)) {
            report(imei, now(), -25.9, 32.6, Map.of("speed", speed / 1.852, "attributes", Map.of())).expectStatus().isNoContent();
            clock.advance(Duration.ofMinutes(1));
        }
        assertThat(alerts(admin)).as("once over the limit since it came back").hasSize(1);
    }

    /** The job, which ends the silence of an entity without a tracker, does not run in between. */
    @Test
    void anOfflineAlertHasEndedWhenTheEntityIsBackBeforeTheNextCheck() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now(), Map.of("ignition", true));
        silence(Duration.ofHours(3));
        assertThat(alerts(admin)).singleElement().satisfies(alert ->
                assertThat(alert).containsEntry("type", "OFFLINE").containsEntry("endedAt", null));

        archive(admin, truck, "archive");
        archive(admin, truck, "unarchive");
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNotNull());
    }

    private void archive(Session admin, Tracked truck, String action) {
        post(admin, "/entities/" + truck.entityId() + "/" + action, null).expectStatus().isOk();
    }

    @Test
    void latePositionsNeitherRaiseNorEndAnAlert() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        details(admin, truck, Map.of("speedLimitKmh", 100)).expectStatus().isOk();
        speeds(admin, truck, 60, 90);
        assertThat(speeds(admin, truck, 10, 130, 130, 130)).isEmpty();
        assertThat(batteries(admin, truck, 20, 3)).isEmpty();

        assertThat(speeds(admin, truck, 70, 130, 130)).hasSize(1);
        assertThat(speeds(admin, truck, 40, 50, 50, 50)).containsExactly("OVERSPEED " + minute(70) + " null");
    }

    private final Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(3));

    private Instant minute(int minute) {
        return start.plusSeconds(60L * minute);
    }

    /** Reports one speed a minute and returns all alerts, newest first, as "TYPE start end". */
    private List<String> speeds(Session admin, Tracked truck, int from, double... speeds) {
        for (int i = 0; i < speeds.length; i++) {
            report(truck.imei(), minute(from + i), -25.9, 32.6, Map.of("speed", speeds[i] / 1.852, "attributes", Map.of()))
                    .expectStatus().isNoContent();
        }
        return summary(admin);
    }

    private List<String> batteries(Session admin, Tracked truck, int from, double... levels) {
        for (int i = 0; i < levels.length; i++) {
            report(truck, minute(from + i), Map.of("batteryLevel", levels[i]));
        }
        return summary(admin);
    }

    private List<String> summary(Session admin) {
        return alerts(admin).stream().map(alert -> alert.get("type") + " " + alert.get("occurredAt") + " " + alert.get("endedAt")).toList();
    }

    private Instant now() {
        return clock.instant();
    }

    private void silence(Duration length) {
        clock.advance(length);
        runJob("ConditionMonitor.checkForSilence");
    }

    private void neverReported(Session admin) {
        trackedVehicle(admin);
    }

    private void allowSilence(Session admin, Tracked truck, int minutes) {
        details(admin, truck, Map.of("offlineAfterMinutes", minutes)).expectStatus().isOk();
    }

    private org.springframework.test.web.servlet.client.RestTestClient.ResponseSpec details(Session admin, Tracked truck, Map<String, Object> changes) {
        var body = new HashMap<String, Object>(Map.of("name", "Truck", "vehicle", Map.of("plate", truck.imei())));
        body.putAll(changes);
        return send(admin, HttpMethod.PUT, "/entities/" + truck.entityId(), body);
    }

    private void report(Tracked truck, Instant at, Map<String, Object> attributes) {
        report(truck.imei(), at, -25.9, 32.6, Map.of("attributes", attributes)).expectStatus().isNoContent();
    }
}
