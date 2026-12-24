package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class FleetTests extends HttpTest {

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
        post(ana, "/sources/" + tracker + "/revoke", null).expectStatus().isNotFound();
        assign(ana, tracker(ana), truck, null).expectStatus().isNotFound();

        assertThat(HttpTest.<List<String>>read(get(ana, "/audit-events"), "$.items[?(@.action == 'NOT_FOUND')].entityId"))
                .containsExactly(truck, tracker, truck, truck);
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
