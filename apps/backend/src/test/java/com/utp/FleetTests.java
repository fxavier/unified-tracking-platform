package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.temporal.ChronoUnit;
import java.time.Instant;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class FleetTests extends HttpTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate transactions;

    /** The open transaction stands for another member's request that has not committed yet. */
    @Test
    void savingAnEntityDoesNotUndoThatItWasArchived() throws Exception {
        var ana = newOrganization();
        var generator = asset(ana, "Gerador");
        try (var thread = Executors.newSingleThreadExecutor()) {
            var saving = Tenant.callAs(ana.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("UPDATE tracked_entity SET status = 'ARCHIVED' WHERE id = ?").param(UUID.fromString(generator)).update();
                var request = thread.submit(() -> send(ana, HttpMethod.PUT, "/entities/" + generator, Map.of("name", "Gerador 2"))
                        .expectStatus().isOk());
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            saving.get(10, TimeUnit.SECONDS);
        }
        get(ana, "/entities/" + generator).expectBody().jsonPath("$.name").isEqualTo("Gerador 2")
                .jsonPath("$.status").isEqualTo("ARCHIVED");
    }

    @Test
    void aTrackerCannotBeAssignedWhileItIsBeingRevoked() throws Exception {
        var ana = newOrganization();
        var truck = vehicle(ana, "AAA-1");
        var tracker = tracker(ana);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var assigning = Tenant.callAs(ana.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("UPDATE tracking_source SET status = 'REVOKED' WHERE id = ?").param(UUID.fromString(tracker)).update();
                var request = thread.submit(() -> assign(ana, tracker, truck, null).expectStatus().isEqualTo(409));
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            assigning.get(10, TimeUnit.SECONDS);
        }
        assertThat(HttpTest.<List<?>>read(get(ana, "/sources/" + tracker + "/assignments"), "$")).isEmpty();
    }

    @Test
    void revokingWaitsForAnAssignmentBeingMadeAndEndsIt() throws Exception {
        var ana = newOrganization();
        var truck = vehicle(ana, "AAA-1");
        var tracker = tracker(ana);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var revoking = Tenant.callAs(ana.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("SELECT id FROM tracking_source WHERE id = ? FOR NO KEY UPDATE").param(UUID.fromString(tracker))
                        .query(UUID.class).single();
                jdbc.sql("""
                                INSERT INTO source_assignment (id, organization_id, source_id, entity_id, valid_during)
                                VALUES (gen_random_uuid(), ?, ?, ?, tstzrange(now() - interval '1 hour', NULL))
                                """)
                        .params(ana.organizationId(), UUID.fromString(tracker), UUID.fromString(truck)).update();
                var request = thread.submit(() -> post(ana, "/sources/" + tracker + "/revoke", null).expectStatus().isNoContent());
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            revoking.get(10, TimeUnit.SECONDS);
        }
        assertThat(HttpTest.<List<String>>read(get(ana, "/sources/" + tracker + "/assignments"), "$[*].to"))
                .hasSize(1).doesNotContainNull();
    }

    @Test
    void endingAnAssignmentWaitsForARevocationAndDoesNotReopenIt() throws Exception {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var assignments = "/sources/" + truck.sourceId() + "/assignments";
        String assignment = read(get(ana, assignments), "$[0].id");
        var later = clock.instant().plus(Duration.ofHours(1)).toString();
        try (var thread = Executors.newSingleThreadExecutor()) {
            var ending = Tenant.callAs(ana.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("SELECT id FROM tracking_source WHERE id = ? FOR NO KEY UPDATE").param(UUID.fromString(truck.sourceId()))
                        .query(UUID.class).single();
                jdbc.sql("UPDATE source_assignment SET valid_during = valid_during WHERE id = ?").param(UUID.fromString(assignment)).update();
                var request = thread.submit(() -> post(ana, assignments + "/" + assignment + "/end", Map.of("to", later))
                        .expectStatus().isEqualTo(409));
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                // The revocation, at a moment after the request arrived.
                jdbc.sql("UPDATE source_assignment SET valid_during = tstzrange(lower(valid_during), ?) WHERE id = ?")
                        .params(Timestamp.from(clock.instant()), UUID.fromString(assignment)).update();
                return request;
            }));
            ending.get(10, TimeUnit.SECONDS);
        }
        assertThat(HttpTest.<List<String>>read(get(ana, assignments), "$[*].to").stream().map(Instant::parse))
                .singleElement().matches(to -> to.isBefore(clock.instant()));
    }

    /** A new owner has the tracker only from the clock tolerance after the revocation, so its assignment is planned. */
    @Test
    void anAssignmentThatHasNotStartedIsGoneWhenTheTrackerIsRevoked() {
        var previous = newOrganization();
        var imei = imei();
        String old = read(post(previous, "/sources", Map.of("externalId", imei)), "$.id");
        var revoked = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        post(previous, "/sources/" + old + "/revoke", null).expectStatus().isNoContent();

        var next = newOrganization();
        var truck = vehicle(next, "BBB-1");
        String tracker = read(post(next, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        String assignment = read(assign(next, tracker, truck, null).expectStatus().isCreated(), "$.id");
        var assignments = "/sources/" + tracker + "/assignments";
        assertThat(Instant.parse(read(get(next, assignments), "$[0].from"))).isAfterOrEqualTo(revoked.plus(Duration.ofMinutes(5)));
        post(next, assignments + "/" + assignment + "/end", Map.of()).expectStatus().isEqualTo(409);
        post(newOrganization(), "/sources", Map.of("externalId", imei)).expectStatus().isEqualTo(409);

        post(next, "/sources/" + tracker + "/revoke", null).expectStatus().isNoContent();
        assertThat(HttpTest.<List<?>>read(get(next, assignments), "$")).isEmpty();

        var third = newOrganization();
        var van = vehicle(third, "CCC-1");
        String last = read(post(third, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        assign(third, last, van, null).expectStatus().isCreated();
        assertThat(Instant.parse(read(get(third, "/sources/" + last + "/assignments"), "$[0].from")))
                .isAfterOrEqualTo(revoked.plus(Duration.ofMinutes(5)));
    }

    @Test
    void aLimitedManagerCannotRevokeATrackerPlannedForAHiddenVehicle() {
        var admin = newOrganization();
        var hidden = vehicle(admin, "AAA-1");
        var manager = member(admin, "MANAGER", false);
        var free = tracker(admin);
        assign(admin, free, hidden, clock.instant().plus(Duration.ofDays(1)).toString()).expectStatus().isCreated();

        post(manager, "/sources/" + free + "/revoke", null).expectStatus().isForbidden();
        assertThat(HttpTest.<List<?>>read(get(admin, "/sources/" + free + "/assignments"), "$")).hasSize(1);

        // One that was on a hidden vehicle in the past concerns it no longer.
        var past = tracker(admin);
        String assignment = read(assign(admin, past, vehicle(admin, "AAA-2"), "2026-01-01T00:00:00Z"), "$.id");
        post(admin, "/sources/" + past + "/assignments/" + assignment + "/end", Map.of("to", "2026-02-01T00:00:00Z"))
                .expectStatus().isNoContent();
        post(manager, "/sources/" + past + "/revoke", null).expectStatus().isNoContent();
        post(admin, "/sources/" + free + "/revoke", null).expectStatus().isNoContent();
    }

    @Test
    void registersVehiclesAndAssets() {
        var ana = newOrganization();
        var truck = vehicle(ana, "aaa 123 mc");
        var generator = asset(ana, "Gerador");

        get(ana, "/entities/" + truck).expectStatus().isOk().expectBody()
                .jsonPath("$.type").isEqualTo("VEHICLE").jsonPath("$.vehicle.plate").isEqualTo("AAA 123 MC");
        get(ana, "/entities/" + generator).expectBody()
                .jsonPath("$.type").isEqualTo("ASSET").jsonPath("$.vehicle").isEmpty();
        assertThat(HttpTest.<List<String>>read(get(ana, "/entities"), "$[*].id")).containsExactlyInAnyOrder(truck, generator);
    }

    @Test
    void editsAndArchives() {
        var ana = newOrganization();
        var truck = vehicle(ana, "AAA-1");
        var tracker = tracker(ana);
        assign(ana, tracker, truck, "2026-01-01T00:00:00Z").expectStatus().isCreated();

        send(ana, HttpMethod.PUT, "/entities/" + truck, Map.of("name", "Hilux 2", "speedLimitKmh", 90,
                "vehicle", Map.of("plate", "AAA-2"))).expectStatus().isOk();
        send(ana, HttpMethod.PUT, "/entities/" + truck, Map.of("name", "No longer a vehicle")).expectStatus().isBadRequest();
        post(ana, "/entities/" + truck + "/archive", null).expectStatus().isOk();

        get(ana, "/entities/" + truck).expectBody().jsonPath("$.vehicle.plate").isEqualTo("AAA-2")
                .jsonPath("$.speedLimitKmh").isEqualTo(90.0).jsonPath("$.status").isEqualTo("ARCHIVED");
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isNull();
        assign(ana, tracker, truck, null).expectStatus().isEqualTo(409);
    }

    @Test
    void anArchivedVehicleComesBackAsItWasButWithoutItsTracker() {
        var ana = newOrganization();
        String truck = read(post(ana, "/entities", Map.of("name", "Hilux", "speedLimitKmh", 90, "offlineAfterMinutes", 30,
                "vehicle", Map.of("plate", "AAA-1", "make", "Toyota"))).expectStatus().isCreated(), "$.id");
        var tracked = track(ana, truck);
        var reported = clock.instant().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
        report(tracked, reported, -25.9, 32.6);
        Object before = read(get(ana, "/entities/" + truck), "$");
        post(ana, "/entities/" + truck + "/archive", null).expectStatus().isOk();
        post(ana, "/entities", Map.of("name", "Copy", "vehicle", Map.of("plate", "AAA-1"))).expectStatus().isEqualTo(409);

        assertThat((Object) read(post(ana, "/entities/" + truck + "/unarchive", null).expectStatus().isOk(), "$")).isEqualTo(before);
        assertThat((Object) read(get(ana, "/entities/" + truck), "$")).isEqualTo(before);
        assertThat(HttpTest.<List<?>>read(history(ana, truck, reported.minusSeconds(1), reported.plusSeconds(1), "OPERATIONS"), "$")).hasSize(1);
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isNull();
        assign(ana, tracked.sourceId(), truck, null).expectStatus().isCreated();
        assertThat(audited(ana, "ENTITY_UNARCHIVED")).containsExactly(truck);
    }

    @Test
    void bringingBackAnEntityInUseOrTwiceChangesNothing() {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        post(ana, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("ACTIVE");
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isEqualTo(truck.entityId());
        assertThat(audited(ana, "ENTITY_UNARCHIVED")).isEmpty();

        post(ana, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk();
        post(ana, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk();
        assign(ana, truck.sourceId(), truck.entityId(), null).expectStatus().isCreated();
        post(ana, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk();
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isEqualTo(truck.entityId());
        assertThat(audited(ana, "ENTITY_UNARCHIVED")).hasSize(1);
    }

    /** The open transaction stands for the first of the two, whose member then assigns a tracker at once. */
    @Test
    void ofTwoWhoBringBackAnEntityAtOnceTheSecondLeavesItsNewTracker() throws Exception {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        post(ana, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk();
        whileOpen(ana, () -> {
            jdbc.sql("UPDATE tracked_entity SET status = 'ACTIVE' WHERE id = ?").param(UUID.fromString(truck.entityId())).update();
            insertAssignment(ana, truck);
        }, () -> post(ana, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk());

        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isEqualTo(truck.entityId());
        assertThat(audited(ana, "ENTITY_UNARCHIVED")).isEmpty();
    }

    @Test
    void archivingWaitsForBringingBackAndWins() throws Exception {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        post(ana, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk();
        whileOpen(ana, () -> jdbc.sql("UPDATE tracked_entity SET status = 'ACTIVE' WHERE id = ?")
                        .param(UUID.fromString(truck.entityId())).update(),
                () -> post(ana, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk());

        get(ana, "/entities/" + truck.entityId()).expectBody().jsonPath("$.status").isEqualTo("ARCHIVED");
    }

    @Test
    void anEntityDeletedMeanwhileCannotBeBroughtBack() throws Exception {
        var ana = newOrganization();
        var generator = asset(ana, "Gerador");
        post(ana, "/entities/" + generator + "/archive", null).expectStatus().isOk();
        whileOpen(ana, () -> jdbc.sql("DELETE FROM tracked_entity WHERE id = ?").param(UUID.fromString(generator)).update(),
                () -> post(ana, "/entities/" + generator + "/unarchive", null).expectStatus().isNotFound());
    }

    /** Assigning at the moment of archiving can leave this behind (ticket 34). */
    @Test
    void aTrackerLeftOnAnArchivedEntityIsTakenOffWhenItComesBack() {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        post(ana, "/entities/" + truck.entityId() + "/archive", null).expectStatus().isOk();
        Tenant.runAs(ana.organizationId(), () -> transactions.executeWithoutResult(status -> insertAssignment(ana, truck)));
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isEqualTo(truck.entityId());

        post(ana, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isOk();
        assertThat((Object) read(get(ana, "/sources"), "$[0].entityId")).isNull();
    }

    /** Sends the request while another member's transaction is open, and expects it to wait. */
    private void whileOpen(Session session, Runnable change, Runnable request) throws Exception {
        try (var thread = Executors.newSingleThreadExecutor()) {
            var waiting = Tenant.callAs(session.organizationId(), () -> transactions.execute(status -> {
                change.run();
                var sent = thread.submit(request);
                assertThatThrownBy(() -> sent.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return sent;
            }));
            waiting.get(10, TimeUnit.SECONDS);
        }
    }

    private void insertAssignment(Session session, Tracked truck) {
        jdbc.sql("""
                        INSERT INTO source_assignment (id, organization_id, source_id, entity_id, valid_during)
                        VALUES (gen_random_uuid(), ?, ?, ?, tstzrange(?, NULL))
                        """)
                .params(session.organizationId(), UUID.fromString(truck.sourceId()), UUID.fromString(truck.entityId()),
                        Timestamp.from(clock.instant())).update();
    }

    private List<String> audited(Session session, String action) {
        return read(get(session, "/audit-events"), "$.items[?(@.action == '" + action + "')].entityId");
    }

    @Test
    void aPlateIsUniqueWithinAnOrganizationOnly() {
        var ana = newOrganization();
        vehicle(ana, "AAA-1");

        post(ana, "/entities", Map.of("name", "Copy", "vehicle", Map.of("plate", "aaa-1"))).expectStatus().isEqualTo(409);
        vehicle(newOrganization(), "AAA-1");
    }

    @Test
    void otherOrganizationsDataLooksMissingAndTheAttemptIsAudited() {
        var ana = newOrganization();
        var other = newOrganization();
        var truck = vehicle(other, "AAA-1");
        var tracker = tracker(other);

        get(ana, "/entities/" + truck).expectStatus().isNotFound();
        post(ana, "/entities/" + truck + "/archive", null).expectStatus().isNotFound();
        post(ana, "/entities/" + truck + "/unarchive", null).expectStatus().isNotFound();
        post(ana, "/sources/" + tracker + "/revoke", null).expectStatus().isNotFound();
        assign(ana, tracker(ana), truck, null).expectStatus().isNotFound();

        assertThat(HttpTest.<List<String>>read(get(ana, "/audit-events"), "$.items[?(@.action == 'NOT_FOUND')].entityId"))
                .containsExactly(truck, tracker, truck, truck, truck);
    }

    @Test
    void aTrackerInUseCannotBeRegisteredAgainUntilItIsRevoked() {
        var ana = newOrganization();
        var imei = imei();
        String id = read(post(ana, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        var other = newOrganization();

        Object refusal = read(post(other, "/sources", Map.of("externalId", imei)).expectStatus().isEqualTo(409), "$");
        assertThat(refusal.toString()).doesNotContain(ana.organizationId().toString()).doesNotContain(imei);

        post(ana, "/sources/" + id + "/revoke", null).expectStatus().isNoContent();
        post(other, "/sources", Map.of("externalId", imei)).expectStatus().isCreated();
    }

    @Test
    void aTrackerReportsForOneEntityAtATimeAndAnEntityHasOneTracker() {
        var ana = newOrganization();
        var truck = vehicle(ana, "AAA-1");
        var van = vehicle(ana, "AAA-2");
        var first = tracker(ana);
        var second = tracker(ana);
        String assignment = read(assign(ana, first, truck, "2026-01-01T00:00:00Z").expectStatus().isCreated(), "$.id");

        assign(ana, first, van, "2026-02-01T00:00:00Z").expectStatus().isEqualTo(409);
        assign(ana, second, truck, "2026-02-01T00:00:00Z").expectStatus().isEqualTo(409);

        // Ending one and starting the next at the same moment leaves neither a gap nor an overlap.
        post(ana, "/sources/" + first + "/assignments/" + assignment + "/end", Map.of("to", "2026-02-01T00:00:00Z"))
                .expectStatus().isNoContent();
        assign(ana, second, truck, "2026-02-01T00:00:00Z").expectStatus().isCreated();
        assign(ana, first, van, "2026-02-01T00:00:00Z").expectStatus().isCreated();
        post(ana, "/sources/" + first + "/assignments/" + assignment + "/end", Map.of()).expectStatus().isEqualTo(409);
    }

    @Test
    void anEndSetForLaterStillAllowsEndingRevokingAndArchivingNow() {
        var admin = newOrganization();
        var later = clock.instant().plus(java.time.Duration.ofDays(7)).toString();
        for (var action : List.of("end", "revoke", "archive")) {
            var truck = trackedVehicle(admin);
            var assignments = "/sources/" + truck.sourceId() + "/assignments";
            var end = assignments + "/" + read(get(admin, assignments), "$[0].id") + "/end";
            post(admin, end, Map.of("to", later)).expectStatus().isNoContent();
            post(admin, action.equals("end") ? end : action.equals("revoke") ? "/sources/" + truck.sourceId() + "/revoke"
                    : "/entities/" + truck.entityId() + "/archive", action.equals("end") ? Map.of() : null).expectStatus().is2xxSuccessful();
            assertThat(java.time.Instant.parse(read(get(admin, assignments), "$[0].to"))).as(action).isBefore(clock.instant().plusSeconds(5));
        }
    }
}
