package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.utp.tracking.TrackingLocks;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ErasureTests extends HttpTest {

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    final JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    @Autowired
    TrackingLocks locks;
    @Autowired
    TransactionTemplate transactions;

    @Test
    void everythingAboutThePeriodIsGoneAndTheRestStays() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var body = geofenceBody("Depósito", truck);
        body.put("alertOnExit", true);
        post(admin, "/geofences", body).expectStatus().isCreated();
        // The same on two days: a trip out of the geofence with an empty battery, and one position without a fix.
        for (var day : List.of(2, 1)) {
            var start = daysAgo(day);
            for (int i = 0; i < 6; i++) {
                report(truck.imei(), start.plusSeconds(60L * i), i < 2 ? -25.900 : -25.950 - i / 100.0, 32.6,
                        Map.of("attributes", Map.of("batteryLevel", i < 3 ? 5 : 90))).expectStatus().isNoContent();
            }
            report(truck.imei(), start.plusSeconds(400), -25.9, 32.6, Map.of("valid", false));
            report(truck.imei(), start.plusSeconds(460), -25.900, 32.6, Map.of());
            report(truck.imei(), start.plusSeconds(520), -25.900, 32.6, Map.of());
        }
        assertThat(positions(admin, truck.entityId())).hasSize(16);
        assertThat(crossings(admin)).hasSize(4);
        assertThat(alerts(admin)).hasSize(4);
        assertThat(quarantined(admin)).isEqualTo(2);
        var exported = export(admin, truck, daysAgo(2));
        var exportedToday = export(admin, truck, daysAgo(1));

        erase(admin, truck, daysAgo(1), null).expectStatus().isAccepted();

        assertThat(positions(admin, truck.entityId())).hasSize(8).allMatch(time -> time.isBefore(daysAgo(1)));
        assertThat(crossings(admin)).hasSize(2);
        assertThat(alerts(admin)).hasSize(2);
        assertThat(quarantined(admin)).isEqualTo(1);
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/latest"), "$.positions")).isEmpty();
        download(exportedToday).expectStatus().isNotFound();
        download(exported).expectStatus().isOk();
        get(admin, "/entities/" + truck.entityId()).expectStatus().isOk();

        erase(admin, truck, null, daysAgo(1)).expectStatus().isAccepted();
        assertThat(positions(admin, truck.entityId())).isEmpty();
        assertThat(alerts(admin)).isEmpty();
        assertThat(quarantined(admin)).isZero();
    }

    @Test
    void afterAnErasureALateOlderPositionIsNotTheLatest() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(7200), -25.9, 32.6);
        report(truck, now.minusSeconds(600), -25.9, 32.6);
        erase(admin, truck, now.minusSeconds(3600), null).expectStatus().isAccepted();

        report(truck, now.minusSeconds(9000), -25.8, 32.6);
        assertThat(positions(admin, truck.entityId())).hasSize(2);
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/latest"), "$.positions")).isEmpty();

        report(truck, Instant.now().plusSeconds(1), -25.8, 32.6);
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/latest"), "$.positions")).hasSize(1);
    }

    @Test
    void aTrackerThatRepeatsAnErasedPlaceIsNotOffline() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(7200), -25.9, 32.6);
        report(truck, now.minusSeconds(600), -25.9, 32.6);
        // The latest position is after the erased period, and Traccar repeats one inside it.
        erase(admin, truck, now.minusSeconds(9000), now.minusSeconds(3600)).expectStatus().isAccepted();
        clock.advance(Duration.ofMinutes(100));
        report(truck, now.minusSeconds(7200), -25.9, 32.6);
        clock.advance(Duration.ofMinutes(100));
        runJob("ConditionMonitor.checkForSilence");
        assertThat(alerts(admin)).isEmpty();
        assertThat(positions(admin, truck.entityId())).hasSize(1);
        assertThat(quarantined(admin)).isZero();
    }

    @Test
    void erasedPositionsNeverComeBack() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(600), -25.9, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(600), Instant.now(), -25.9, 32.6);
        erase(admin, truck, null, null).expectStatus().isAccepted();

        Runnable again = () -> {
            report(truck, now.minusSeconds(600), -25.9, 32.6);
            report(truck, now.minusSeconds(500), -25.9, 32.6);
            report(truck.imei(), now.minusSeconds(400), -25.9, 32.6, Map.of("valid", false));
            runJob("TraccarSync.reconcile");
            assertThat(quarantined(admin)).isZero();
        };
        again.run();
        assertThat(positions(admin, truck.entityId())).isEmpty();
        // Neither through another tracker that is later said to have been on the entity.
        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        var imei = imei();
        String other = read(post(admin, "/sources", Map.of("externalId", imei)), "$.id");
        assign(admin, other, truck.entityId(), now.plusSeconds(3600).toString()).expectStatus().isCreated();
        report(imei, now.minusSeconds(550), -25.9, 32.6, Map.of());
        assertThat(positions(admin, truck.entityId())).isEmpty();

        // Nor after the entity is deleted and its tracker registered again.
        send(admin, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isNoContent();
        String same = read(post(admin, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        var next = vehicle(admin, "NEXT");
        assign(admin, same, next, daysAgo(1).toString()).expectStatus().isCreated();
        long before = quarantined(admin);
        report(truck, now.minusSeconds(600), -25.9, 32.6);
        assertThat(quarantined(admin)).isEqualTo(before);
        assertThat(positions(admin, next)).isEmpty();

        report(truck, Instant.now().plusSeconds(1), -25.9, 32.6);
        assertThat(positions(admin, next)).hasSize(1);
    }

    @Test
    void anotherEntityThatUsedTheSameTrackerKeepsItsData() {
        var admin = newOrganization();
        var first = vehicle(admin, "AAA-1");
        var second = vehicle(admin, "AAA-2");
        var imei = imei();
        String tracker = read(post(admin, "/sources", Map.of("externalId", imei)), "$.id");
        var moved = daysAgo(1);
        String assignment = read(assign(admin, tracker, first, daysAgo(3).toString()), "$.id");
        post(admin, "/sources/" + tracker + "/assignments/" + assignment + "/end", Map.of("to", moved.toString())).expectStatus().isNoContent();
        assign(admin, tracker, second, moved.toString()).expectStatus().isCreated();
        for (var time : List.of(moved.minusSeconds(60), moved, moved.plusSeconds(60))) {
            report(imei, time, -25.9, 32.6, Map.of()).expectStatus().isNoContent();
            TRACCAR.received(imei, time, time, -25.9, 32.6);
        }

        erase(admin, new Tracked(first, tracker, imei), null, null).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");

        assertThat(positions(admin, first)).isEmpty();
        assertThat(positions(admin, second)).containsExactly(moved, moved.plusSeconds(60));
        assertThat(TRACCAR.positionsOf(imei)).containsExactly(moved, moved.plusSeconds(60));
    }

    /** The first owner's tracker had a clock that runs ahead, so UTP holds a position recorded after it was revoked. */
    @Test
    void erasingDoesNotReachWhatTheNextOwnerRecordedAfterTheTrackerWasRevoked() {
        var previous = newOrganization();
        var theirs = vehicle(previous, "AAA-1");
        var imei = imei();
        String tracker = read(post(previous, "/sources", Map.of("externalId", imei)), "$.id");
        var assigned = daysAgo(1);
        assign(previous, tracker, theirs, assigned.toString()).expectStatus().isCreated();
        var revoked = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var ahead = revoked.plusSeconds(230);
        for (var time : List.of(assigned, ahead)) {
            report(imei, time, -25.9, 32.6, Map.of()).expectStatus().isNoContent();
            TRACCAR.received(imei, time, time.equals(ahead) ? revoked : time, -25.9, 32.6);
        }
        post(previous, "/sources/" + tracker + "/revoke", null).expectStatus().isNoContent();

        clock.advance(Duration.ofMinutes(1));
        var next = newOrganization();
        var truck = vehicle(next, "BBB-1");
        String same = read(post(next, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        assign(next, same, truck, null).expectStatus().isCreated();
        clock.advance(Duration.ofMinutes(7));
        // The previous owner may still hold something dated so soon after the revocation, so this is not the new owner's.
        for (var time : List.of(revoked.plusSeconds(120), revoked.plusSeconds(240))) {
            report(imei, time, -25.9, 32.6, Map.of()).expectStatus().isNoContent();
        }
        var later = List.of(revoked.plusSeconds(330), revoked.plusSeconds(390), revoked.plusSeconds(450));
        for (var time : later) {
            report(imei, time, -25.9, 32.6, Map.of()).expectStatus().isNoContent();
            TRACCAR.received(imei, time, time, -25.9, 32.6);
        }

        erase(previous, new Tracked(theirs, tracker, imei), null, null).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");

        assertThat(completedAt(previous)).isNotNull();
        assertThat(TRACCAR.positionsOf(imei)).containsExactlyElementsOf(later);
        assertThat(owner.sql("SELECT count(*) FROM position WHERE entity_id = ?").param(UUID.fromString(theirs))
                .query(Long.class).single()).isZero();
        assertThat(positions(next, truck)).containsExactlyInAnyOrderElementsOf(later);
        assertThat(quarantined(next)).isZero();
    }

    @Test
    void aPeriodAfterTheRevocationIsErasedFromTraccarToo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var received = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var ahead = received.plusSeconds(230);
        report(truck, ahead, -25.9, 32.6);
        TRACCAR.received(truck.imei(), ahead, received, -25.9, 32.6);
        clock.advance(Duration.ofMinutes(2));
        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        clock.advance(Duration.ofMinutes(3));

        erase(admin, truck, received.plusSeconds(180), null).expectStatus().isAccepted();
        assertThat(completedAt(admin)).isNull();
        runJob("TraccarErasure.erase");

        assertThat(completedAt(admin)).isNotNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).isEmpty();
    }

    @Test
    void whatWasQuarantinedWithATimeAfterTheRevocationIsErasedToo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var received = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        report(truck.imei(), received.plusSeconds(180), -25.9, 32.6, Map.of("valid", false)).expectStatus().isNoContent();
        report(truck, received.minusSeconds(60), -25.9, 32.6);
        report(truck, received.plusSeconds(230), -25.9, 32.6);
        assertThat(quarantined(admin)).isOne();
        post(admin, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();
        clock.advance(Duration.ofMinutes(5));

        erase(admin, truck, null, null).expectStatus().isAccepted();

        assertThat(quarantined(admin)).isZero();
    }

    @Test
    void theNextOwnerDoesNotReachWhatThePreviousOneHoldsFromAfterTheRevocation() {
        var previous = newOrganization();
        var truck = trackedVehicle(previous);
        var revoked = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var ahead = revoked.plusSeconds(230);
        report(truck, ahead, -25.9, 32.6);
        TRACCAR.received(truck.imei(), ahead, revoked, -25.9, 32.6);
        post(previous, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();

        clock.advance(Duration.ofMinutes(1));
        var next = newOrganization();
        var theirs = vehicle(next, "BBB-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        assign(next, tracker, theirs, daysAgo(1).toString()).expectStatus().isCreated();
        clock.advance(Duration.ofMinutes(10));
        TRACCAR.received(truck.imei(), revoked.plusSeconds(360), revoked.plusSeconds(360), -25.9, 32.6);
        erase(next, new Tracked(theirs, tracker, truck.imei()), null, null).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");

        assertThat(completedAt(next)).isNotNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(ahead);
    }

    @Test
    void erasingDoesNotReachWhatAPreviousOwnerRecorded() {
        var previous = newOrganization();
        var truck = trackedVehicle(previous);
        TRACCAR.received(truck.imei(), now.minusSeconds(600), now.minusSeconds(600), -25.9, 32.6);
        post(previous, "/sources/" + truck.sourceId() + "/revoke", null).expectStatus().isNoContent();

        var next = newOrganization();
        var theirs = vehicle(next, "AAA-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", truck.imei())).expectStatus().isCreated(), "$.id");
        assign(next, tracker, theirs, daysAgo(1).toString()).expectStatus().isCreated();
        // Past the clock tolerance, so that the new owner has had the tracker for a while.
        clock.advance(Duration.ofMinutes(10));
        erase(next, new Tracked(theirs, tracker, truck.imei()), null, null).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");

        assertThat(completedAt(next)).isNotNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(now.minusSeconds(600));
    }

    @Test
    void whatWasStoredBeforeAnAssignmentWasEndedInThePastIsErasedToo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var next = vehicle(admin, "NEXT");
        for (var time : List.of(now.minusSeconds(7200), now.minusSeconds(3600), now.minusSeconds(1800))) {
            report(truck, time, -25.9, 32.6);
            TRACCAR.received(truck.imei(), time, time, -25.9, 32.6);
        }
        String assignment = read(get(admin, "/sources/" + truck.sourceId() + "/assignments"), "$[0].id");
        post(admin, "/sources/" + truck.sourceId() + "/assignments/" + assignment + "/end",
                Map.of("to", now.minusSeconds(5400).toString())).expectStatus().isNoContent();
        assign(admin, truck.sourceId(), next, now.minusSeconds(5400).toString()).expectStatus().isCreated();
        report(truck, now.minusSeconds(60), -25.9, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(60), now.minusSeconds(60), -25.9, 32.6);

        erase(admin, truck, null, null).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(now.minusSeconds(60));
        report(truck, now.minusSeconds(3600), -25.9, 32.6);
        assertThat(positions(admin, truck.entityId())).isEmpty();
        assertThat(positions(admin, next)).containsExactly(now.minusSeconds(60));
        assertThat(quarantined(admin)).isZero();
    }

    @Test
    void whatATrackerWithAFastClockSentIsErasedFromTraccarToo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        TRACCAR.received(truck.imei(), now.plusSeconds(3 * 3600), now.minusSeconds(600), -25.9, 32.6);
        erase(admin, truck, null, null).expectStatus().isAccepted();
        TRACCAR.received(truck.imei(), now.plusSeconds(3600), now.plusSeconds(3600), -25.9, 32.6);
        runJob("TraccarErasure.erase");
        assertThat(completedAt(admin)).isNotNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(now.plusSeconds(3600));
    }

    /** Holding the lock stands for an erasure, or a position being stored, that has not committed yet. */
    @Test
    void exportsAndDeletionsWaitForWhatIsHappeningToTheEntity() throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var waiting = new ArrayList<Future<?>>();
            transactions.executeWithoutResult(status -> {
                locks.entity(UUID.fromString(truck.entityId()));
                waiting.add(threads.submit(() -> send(admin, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isNoContent()));
                assertThatThrownBy(() -> waiting.get(0).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                waiting.add(threads.submit(() -> requestExport(admin, truck, daysAgo(1)).expectStatus().isNotFound()));
                assertThatThrownBy(() -> waiting.get(1).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            });
            for (var request : waiting) {
                request.get(10, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void anExportThatCameFirstIsMadeBeforeTheEntityIsDeleted() throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var waiting = new ArrayList<Future<?>>();
            transactions.executeWithoutResult(status -> {
                locks.entity(UUID.fromString(truck.entityId()));
                waiting.add(threads.submit(() -> requestExport(admin, truck, daysAgo(1)).expectStatus().isCreated()));
                assertThatThrownBy(() -> waiting.get(0).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                waiting.add(threads.submit(() -> send(admin, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isNoContent()));
                assertThatThrownBy(() -> waiting.get(1).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            });
            for (var request : waiting) {
                request.get(10, TimeUnit.SECONDS);
            }
        }
    }

    /** Holding the lock stands for an erasure under way. */
    @Test
    void deletingAndBringingBackAtOnceDoNotWaitForEachOther() throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var path = "/entities/" + truck.entityId();
        post(admin, path + "/archive", null).expectStatus().isOk();
        try (var threads = Executors.newFixedThreadPool(2)) {
            var waiting = new ArrayList<Future<?>>();
            transactions.executeWithoutResult(status -> {
                locks.entity(UUID.fromString(truck.entityId()));
                waiting.add(threads.submit(() -> send(admin, HttpMethod.DELETE, path, null).expectStatus().isNoContent()));
                assertThatThrownBy(() -> waiting.get(0).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                waiting.add(threads.submit(() -> post(admin, path + "/unarchive", null).expectStatus().isNotFound()));
                assertThatThrownBy(() -> waiting.get(1).get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            });
            for (var request : waiting) {
                request.get(10, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void anEndHandledAfterTheErasureDoesNotComeBack() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck.imei(), daysAgo(2), -25.9, 32.6, Map.of("attributes", Map.of("batteryLevel", 5)));
        assertThat(alerts(admin)).hasSize(1);
        owner.sql("REVOKE UPDATE ON alert FROM utp_app").update();
        try {
            report(truck.imei(), daysAgo(1), -25.9, 32.6, Map.of("attributes", Map.of("batteryLevel", 90)));
        } finally {
            owner.sql("GRANT UPDATE ON alert TO utp_app").update();
        }
        assertThat(alerts(admin).getFirst().get("endedAt")).isNull();
        erase(admin, truck, daysAgo(1), null).expectStatus().isAccepted();
        clock.advance(Duration.ofMinutes(2));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            runJob("EventRetries.retry");
            assertThat(alerts(admin)).isEmpty();
        });
    }

    @Test
    void anErasureIsCompleteOnlyWhenTraccarsCopyIsGone() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        TRACCAR.received(truck.imei(), now.minusSeconds(600), now.minusSeconds(600), -25.9, 32.6);
        TRACCAR.received(truck.imei(), daysAgo(3), daysAgo(3), -25.9, 32.6);
        erase(admin, truck, daysAgo(1), null).expectStatus().isAccepted();
        assertThat(completedAt(admin)).isNull();

        TRACCAR.down = true;
        runJob("TraccarErasure.erase");
        assertThat(completedAt(admin)).isNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).hasSize(2);

        TRACCAR.down = false;
        runJob("TraccarErasure.erase");
        assertThat(completedAt(admin)).isNotNull();
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(daysAgo(3));

        // The tracker delivers later what it had recorded without coverage.
        TRACCAR.received(truck.imei(), now.minusSeconds(500), now, -25.9, 32.6);
        clock.advance(Duration.ofHours(25));
        runJob("TraccarErasure.erase");
        assertThat(TRACCAR.positionsOf(truck.imei())).containsExactly(daysAgo(3));
    }

    @Test
    void anErasureThatFailsInTraccarHoldsUpNoOther() {
        var admin = newOrganization();
        // One on either side, because the order in which they are erased is not defined.
        var trucks = List.of(trackedVehicle(admin), trackedVehicle(admin), trackedVehicle(admin));
        for (var truck : trucks) {
            TRACCAR.received(truck.imei(), now.minusSeconds(600), now.minusSeconds(600), -25.9, 32.6);
            erase(admin, truck, daysAgo(1), null).expectStatus().isAccepted();
        }
        TRACCAR.failures.put(trucks.get(1).imei(), FakeTraccar.Failure.ERROR);
        runJob("TraccarErasure.erase");
        assertThat(trucks).extracting(truck -> TRACCAR.positionsOf(truck.imei()).size()).containsExactly(0, 1, 0);
        assertThat(HttpTest.<List<?>>read(get(admin, "/erasures"), "$[?(@.completedAt == null)]")).hasSize(1);

        TRACCAR.failures.clear();
        runJob("TraccarErasure.erase");
        assertThat(HttpTest.<List<?>>read(get(admin, "/erasures"), "$[?(@.completedAt == null)]")).isEmpty();
    }

    @Test
    void anEntityThatNeverHadATrackerIsCompleteAtOnce() {
        var admin = newOrganization();
        erase(admin, new Tracked(asset(admin, "Gerador"), null, null), null, null).expectStatus().isAccepted();
        assertThat(completedAt(admin)).isNotNull();
    }

    @Test
    void onlyAdministratorsMayEraseAndItIsAuditedWithoutCoordinates() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(60), -25.9123, 32.6123);
        for (var role : List.of("MANAGER", "OPERATOR", "VIEWER")) {
            var member = member(admin, role, true);
            erase(member, truck, null, null).expectStatus().isForbidden();
            get(member, "/erasures").expectStatus().isForbidden();
            send(member, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isForbidden();
        }
        erase(newOrganization(), truck, null, null).expectStatus().isNotFound();
        erase(admin, truck, null, clock.instant().plusSeconds(60)).expectStatus().isBadRequest();
        erase(admin, truck, now, now).expectStatus().isBadRequest();
        send(admin, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isEqualTo(409);

        erase(admin, truck, daysAgo(1), null).expectStatus().isAccepted();
        var log = new String(get(admin, "/audit-events").expectBody().returnResult().getResponseBody());
        assertThat(log).contains("DATA_ERASED", daysAgo(1).toString());
        // Without the times, whose seconds can look like a coordinate.
        assertThat(log.replaceAll("T[\\d:.]+Z", "")).doesNotContain("25.9123").doesNotContain("32.6123");
        send(admin, HttpMethod.DELETE, "/entities/" + truck.entityId(), null).expectStatus().isNoContent();
        get(admin, "/entities/" + truck.entityId()).expectStatus().isNotFound();
    }

    private Instant daysAgo(int days) {
        return now.minus(Duration.ofDays(days));
    }

    private RestTestClient.ResponseSpec erase(Session session, Tracked truck, Instant from, Instant to) {
        var period = new HashMap<String, String>();
        period.put("from", from == null ? null : from.toString());
        period.put("to", to == null ? null : to.toString());
        return post(session, "/entities/" + truck.entityId() + "/erasure", period);
    }

    private String completedAt(Session admin) {
        return read(get(admin, "/erasures").expectStatus().isOk(), "$[0].completedAt");
    }

    private List<Instant> positions(Session admin, String entityId) {
        return HttpTest.<List<String>>read(history(admin, entityId, now.minus(Duration.ofDays(5)), now.plus(Duration.ofDays(1)),
                "PRIVACY_REQUEST").expectStatus().isOk(), "$[*].recordedAt").stream().map(Instant::parse).toList();
    }

    private long quarantined(Session admin) {
        return HttpTest.<List<Integer>>read(get(admin, "/tracking/quarantine"), "$[*].count").stream().mapToInt(count -> count).sum();
    }

    private String export(Session admin, Tracked truck, Instant from) {
        return read(requestExport(admin, truck, from).expectStatus().isCreated(), "$.path");
    }

    private RestTestClient.ResponseSpec requestExport(Session admin, Tracked truck, Instant from) {
        return post(admin, "/exports", Map.of("entityId", truck.entityId(), "kind", "HISTORY", "from", from.toString(),
                "to", from.plusSeconds(3600).toString(), "purpose", "PRIVACY_REQUEST"));
    }

    private RestTestClient.ResponseSpec download(String path) {
        return http.get().uri(URI.create("/api/v1" + path)).exchange();
    }
}
