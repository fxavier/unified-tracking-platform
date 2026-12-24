package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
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
