package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class ReconciliationTests extends HttpTest {

    @Autowired
    MeterRegistry metrics;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Test
    void aTrackerRegisteredInUtpIsRegisteredInTraccarToo() {
        var admin = newOrganization();
        TRACCAR.down = true;
        var imei = trackedVehicle(admin).imei();
        runJob("TraccarSync.registerTrackers");
        assertThat(TRACCAR.knows(imei)).isFalse();

        TRACCAR.down = false;
        runJob("TraccarSync.registerTrackers");
        runJob("TraccarSync.registerTrackers");
        assertThat(TRACCAR.knows(imei)).isTrue();
    }

    @Test
    void positionsThatWereNeverForwardedAreRecovered() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        reconcile();
        // One arrived the usual way and must not be stored again.
        report(truck, now.minusSeconds(50), -25.90, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(50), Instant.now(), -25.90, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(40), Instant.now(), -25.91, 32.6);
        reconcile();
        reconcile();
        assertThat(recordedTimes(admin, truck)).containsExactly(now.minusSeconds(50), now.minusSeconds(40));
    }

    @Test
    void readingAPositionAgainDoesNotMakeATrackerLookAlive() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        reconcile();
        report(truck, now.minusSeconds(50), -25.90, 32.6);
        var withoutFix = Map.<String, Object>of("valid", false, "serverTime", clock.instant().toString());
        report(truck.imei(), now.minusSeconds(40), 0, 0, withoutFix).expectStatus().isNoContent();
        TRACCAR.received(truck.imei(), now.minusSeconds(50), now, -25.90, 32.6);
        var reportedAt = lastReportedAt(admin);
        assertThat(reportedAt).isNotNull();

        clock.advance(Duration.ofMinutes(30));
        reconcile();
        // Nor does Traccar trying again to deliver what UTP already has.
        report(truck.imei(), now.minusSeconds(40), 0, 0, withoutFix).expectStatus().isNoContent();
        assertThat(lastReportedAt(admin)).isEqualTo(reportedAt);

        TRACCAR.received(truck.imei(), now.minusSeconds(30), Instant.now(), -25.91, 32.6);
        reconcile();
        assertThat(lastReportedAt(admin)).isNotEqualTo(reportedAt);
    }

    @Test
    void aMissedReportCountsFromWhenTraccarReceivedIt() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        reconcile();
        report(truck, now, -25.90, 32.6);
        clock.advance(Duration.ofHours(3));
        runJob("ConditionMonitor.checkForSilence");
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNull());
        // The old place again, both before and after the entity went offline.
        TRACCAR.received(truck.imei(), now, now.plus(Duration.ofHours(1)), -25.90, 32.6);
        reconcile();
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isNull());
        var received = now.plus(Duration.ofMinutes(150));
        // Long enough for the next run to read everything again, old places included.
        clock.advance(Duration.ofMinutes(30));
        TRACCAR.received(truck.imei(), now, received, -25.90, 32.6);
        reconcile();
        assertThat(alerts(admin)).singleElement().satisfies(alert -> assertThat(alert.get("endedAt")).isEqualTo(received.toString()));
        assertThat(lastReportedAt(admin)).isEqualTo(received.toString());

        clock.advance(Duration.ofMinutes(61));
        reconcile();
        runJob("ConditionMonitor.checkForSilence");
        assertThat(alerts(admin)).as("silent for more than two hours since then").hasSize(2);
    }

    @Test
    void afterAnOutageItGoesBackFarEnough() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        reconcile();
        TRACCAR.received(truck.imei(), now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(1)), -25.91, 32.6);
        // Recorded without coverage before the outage and delivered during it.
        TRACCAR.received(truck.imei(), now.minus(Duration.ofHours(8)), now.plus(Duration.ofHours(1)), -25.92, 32.6);
        clock.advance(Duration.ofHours(5));
        TRACCAR.down = true;
        reconcile();
        TRACCAR.down = false;
        assertThat(recordedTimes(admin, truck)).isEmpty();
        clock.advance(Duration.ofMinutes(10));
        reconcile();
        assertThat(recordedTimes(admin, truck)).containsExactly(now.minus(Duration.ofHours(8)), now.plus(Duration.ofHours(1)));
    }

    // The tracker had no coverage for days, and found some just when UTP was down.
    @Test
    void whatATrackerDeliversDaysLateDuringAnOutageIsRecoveredToo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        reconcile();
        TRACCAR.received(truck.imei(), now.minus(Duration.ofDays(6)), now.plus(Duration.ofMinutes(30)), -25.92, 32.6);
        clock.advance(Duration.ofHours(1));
        var before = recovered();
        reconcile();
        assertThat(HttpTest.<List<?>>read(history(admin, truck.entityId(), now.minus(Duration.ofDays(7)), now.minus(Duration.ofDays(5)),
                "OPERATIONS"), "$")).hasSize(1);
        assertThat(recovered() - before).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource
    void aTrackerThatFailsStopsNoOtherAndIsTriedAgainFromTheSameMoment(FakeTraccar.Failure failure) {
        var admin = newOrganization();
        var broken = trackedVehicle(admin);
        var truck = trackedVehicle(admin);
        reconcile();
        TRACCAR.received(broken.imei(), now.minusSeconds(40), Instant.now(), -25.91, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(40), Instant.now(), -25.91, 32.6);
        TRACCAR.failures.put(broken.imei(), failure);
        reconcile();
        assertThat(recordedTimes(admin, truck)).hasSize(1);
        assertThat(recordedTimes(admin, broken)).isEmpty();

        // Runs that fail for this one do not count, however many there are.
        clock.advance(Duration.ofHours(3));
        reconcile();
        TRACCAR.failures.clear();
        reconcile();
        assertThat(recordedTimes(admin, broken)).hasSize(1);
        assertThat(recordedTimes(admin, truck)).hasSize(1);
    }

    @Test
    void recoveredPositionsRaiseNoAlertWhenNewerOnesAreKnown() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var fence = geofenceBody("Armazém", truck);
        fence.put("alertOnExit", true);
        post(admin, "/geofences", fence).expectStatus().isCreated();
        reconcile();
        report(truck, now, -25.9, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(50), Instant.now(), -26.5, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(40), Instant.now(), -26.5, 32.6);
        reconcile();
        assertThat(recordedTimes(admin, truck)).hasSize(3);
        assertThat(crossings(admin)).isEmpty();
        assertThat(alerts(admin)).isEmpty();
    }

    @Test
    void aNewOwnerNeverReceivesWhatATrackerSentBefore() {
        var previous = newOrganization();
        var truck = trackedVehicle(previous);
        TRACCAR.received(truck.imei(), now.minusSeconds(600), now.minusSeconds(600), -25.91, 32.6);
        post(previous, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();

        var next = newOrganization();
        var other = vehicle(next, "AAA-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        assign(next, tracker, other, now.minus(Duration.ofDays(1)).toString()).expectStatus().isCreated();
        reconcile();
        var theirs = new Tracked(other, tracker, truck.imei());
        assertThat(recordedTimes(next, theirs)).isEmpty();

        // Nor when the tracker, or Traccar trying again, delivers it only now.
        report(theirs, now.minusSeconds(500), -25.91, 32.6);
        assertThat(recordedTimes(next, theirs)).isEmpty();
        assertThat(HttpTest.<List<?>>read(get(next, "/tracking/quarantine"), "$")).isEmpty();
        // The new owner has the tracker once the clock tolerance has passed since the revocation.
        clock.advance(Duration.ofMinutes(10));
        report(theirs, clock.instant(), -25.91, 32.6);
        assertThat(HttpTest.<List<?>>read(get(next, "/tracking/latest"), "$.positions")).hasSize(1);
        post(previous, "/sources", Map.of("externalId", truck.imei())).expectStatus().isEqualTo(409);
    }

    @Test
    void aPlaceFromThePreviousOwnerIsNotStoredButShowsThatTheTrackerReports() {
        var previous = newOrganization();
        var truck = trackedVehicle(previous);
        report(truck, now, -25.91, 32.6);
        post(previous, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        clock.advance(Duration.ofHours(1));
        var next = newOrganization();
        var other = vehicle(next, "AAA-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        assign(next, tracker, other, null).expectStatus().isCreated();
        clock.advance(Duration.ofMinutes(1));
        assertThat(lastReportedAt(next)).isNull();

        report(truck, now, -25.91, 32.6);
        assertThat(lastReportedAt(next)).isNotNull();
        assertThat(HttpTest.<List<?>>read(get(next, "/tracking/latest"), "$.positions")).isEmpty();
        assertThat(HttpTest.<List<?>>read(get(next, "/tracking/quarantine"), "$")).isEmpty();
    }

    @Test
    void whatATrackerRecordsWhileNobodyHasItReachesNoNewOwner() {
        var previous = newOrganization();
        var truck = trackedVehicle(previous);
        post(previous, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        clock.advance(Duration.ofHours(1));

        var next = newOrganization();
        var other = vehicle(next, "AAA-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        assign(next, tracker, other, now.minus(Duration.ofDays(1)).toString()).expectStatus().isCreated();
        var theirs = new Tracked(other, tracker, truck.imei());
        report(theirs, now.plus(Duration.ofMinutes(30)), -25.91, 32.6);

        assertThat(recordedTimes(next, theirs)).isEmpty();
    }

    @Test
    void revokingATrackerDoesNotLoseWhatItSentBefore() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        TRACCAR.received(truck.imei(), now.minusSeconds(600), Instant.now(), -25.91, 32.6);
        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        TRACCAR.received(truck.imei(), Instant.now().plusSeconds(1), Instant.now().plusSeconds(1), -25.92, 32.6);
        clock.advance(Duration.ofSeconds(5));
        reconcile();
        assertThat(recordedTimes(admin, truck)).containsExactly(now.minusSeconds(600));
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/quarantine"), "$")).isEmpty();
    }

    @Test
    void aPositionFromATrackerWithAWrongClockIsNotAcceptedLater() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        TRACCAR.received(truck.imei(), now.plus(Duration.ofHours(2)), Instant.now(), -25.91, 32.6);
        clock.advance(Duration.ofHours(3));
        reconcile();
        assertThat(recordedTimes(admin, truck)).isEmpty();
    }

    private String lastReportedAt(Session session) {
        return read(asPlatformAdministrator(HttpMethod.GET, "/platform/organizations/" + session.organizationId() + "/trackers", null),
                "$[0].lastReportedAt");
    }

    private double recovered() {
        return metrics.counter("utp.positions.recovered").count();
    }

    private void reconcile() {
        runJob("TraccarSync.reconcile");
    }

    private List<Instant> recordedTimes(Session session, Tracked truck) {
        return HttpTest.<List<String>>read(history(session, truck.entityId(), now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)),
                "OPERATIONS").expectStatus().isOk(), "$[*].recordedAt").stream().map(Instant::parse).toList();
    }
}
