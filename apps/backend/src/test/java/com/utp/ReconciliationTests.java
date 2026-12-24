package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ReconciliationTests extends HttpTest {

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
        assertThat(recordedTimes(next, new Tracked(other, tracker, truck.imei()))).isEmpty();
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

    private void reconcile() {
        runJob("TraccarSync.reconcile");
    }

    private List<Instant> recordedTimes(Session session, Tracked truck) {
        return HttpTest.<List<String>>read(history(session, truck.entityId(), now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)),
                "OPERATIONS").expectStatus().isOk(), "$[*].recordedAt").stream().map(Instant::parse).toList();
    }
}
