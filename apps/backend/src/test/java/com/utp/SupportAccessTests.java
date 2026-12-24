package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class SupportAccessTests extends HttpTest {

    @Test
    void withoutAGrantStaffSeeOnlyWhetherTrackersReport() {
        var admin = newOrganization();
        member(admin, "VIEWER", true);
        var truck = trackedVehicle(admin);
        var silent = imei();
        post(admin, "/sources", Map.of("externalId", silent)).expectStatus().isCreated();
        // Unusable, but the tracker works.
        report(truck.imei(), clock.instant(), 0, 0, Map.of("valid", false)).expectStatus().isNoContent();

        var organizations = HttpTest.<List<Map<String, Object>>>read(asPlatformAdministrator(HttpMethod.GET, "/platform/organizations", null),
                "$[?(@.id == '" + admin.organizationId() + "')]");
        assertThat(organizations).singleElement().satisfies(organization -> assertThat(organization)
                .containsOnlyKeys("id", "name", "timeZone", "status", "memberCount").containsEntry("memberCount", 2));

        var path = "/platform/organizations/" + admin.organizationId() + "/trackers";
        var trackers = HttpTest.<List<Map<String, Object>>>read(asPlatformAdministrator(HttpMethod.GET, path, null), "$");
        assertThat(trackers).hasSize(2).allSatisfy(tracker -> assertThat(tracker).containsOnlyKeys("externalId", "lastReportedAt"));
        assertThat(trackers).filteredOn("externalId", truck.imei()).extracting("lastReportedAt").doesNotContainNull();
        assertThat(trackers).filteredOn("externalId", silent).extracting("lastReportedAt").containsOnlyNulls();
        get(admin, path).expectStatus().isForbidden();

        for (var view : views(truck)) {
            get(staff(admin), view).expectStatus().isForbidden();
        }
        assertThat(HttpTest.<List<?>>read(get(staff(admin), "/me"), "$.supported[?(@.id == '" + admin.organizationId() + "')]")).isEmpty();
    }

    @Test
    void aGrantLastsADayAndAllowsLookingOnly() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, clock.instant().minusSeconds(60), -25.9, 32.6);
        var other = newOrganization();
        grant(admin);
        post(admin, "/support-access", null).expectStatus().isEqualTo(409);
        var staff = staff(admin);

        for (var view : views(truck)) {
            get(staff, view).expectStatus().isOk();
        }
        assertThat(HttpTest.<List<?>>read(get(staff, "/tracking/latest"), "$.positions")).hasSize(1);
        assertThat(HttpTest.<List<String>>read(get(staff, "/me"), "$.supported[*].id")).contains(admin.organizationId().toString());
        history(staff, truck.entityId(), clock.instant().minusSeconds(3600), clock.instant(), null).expectStatus().isBadRequest();

        var period = Map.of("from", clock.instant().minusSeconds(3600).toString(), "to", clock.instant().toString());
        post(staff, "/exports", Map.of("entityId", truck.entityId(), "kind", "TRIPS", "purpose", "OPERATIONS",
                "from", period.get("from"), "to", period.get("to"))).expectStatus().isForbidden();
        post(staff, "/entities", Map.of("name", "x")).expectStatus().isForbidden();
        post(staff, "/entities/" + truck.entityId() + "/unarchive", null).expectStatus().isForbidden();
        post(staff, "/entities/" + truck.entityId() + "/erasure", period).expectStatus().isForbidden();
        post(staff, "/geofences", geofenceBody("x", truck)).expectStatus().isForbidden();
        send(staff, HttpMethod.PUT, "/my-settings", Map.of("alertEmails", true)).expectStatus().isForbidden();
        send(staff, HttpMethod.DELETE, "/support-access", null).expectStatus().isForbidden();
        for (var closed : List.of("/entities/" + truck.entityId(), "/sources/" + truck.sourceId() + "/assignments", "/members", "/audit-events", "/organization", "/erasures", "/tracking/quarantine", "/support-access", "/my-settings")) {
            get(staff, closed).expectStatus().isForbidden();
        }
        get(staff(other), "/tracking/latest").expectStatus().isForbidden();

        clock.advance(Duration.ofHours(24).minusMinutes(1));
        get(staff, "/tracking/latest").expectStatus().isOk();
        clock.advance(Duration.ofMinutes(1));
        get(staff, "/tracking/latest").expectStatus().isForbidden();
        assertThat(HttpTest.<Object>read(get(admin, "/support-access"), "$.until")).isNull();
        grant(admin);
        get(staff, "/tracking/latest").expectStatus().isOk();
    }

    @Test
    void anAdministratorCanEndItEarly() {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        post(manager, "/support-access", null).expectStatus().isForbidden();
        grant(admin);
        get(staff(admin), "/alerts").expectStatus().isOk();
        send(admin, HttpMethod.DELETE, "/support-access", null).expectStatus().isNoContent();
        get(staff(admin), "/alerts").expectStatus().isForbidden();
        send(admin, HttpMethod.DELETE, "/support-access", null).expectStatus().isNoContent();

        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[*].action"))
                .containsExactly("SUPPORT_ACCESS_ENDED", "ALERTS_VIEWED", "SUPPORT_ACCESS_GRANTED", "INVITATION_ACCEPTED", "MEMBER_INVITED",
                        "INVITATION_ACCEPTED", "ORGANIZATION_CREATED");
    }

    @Test
    void everyViewIsInTheOrganizationsAuditLogUnderTheStaffMembersName() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        grant(admin);
        var staff = staff(admin);
        views(truck).forEach(view -> get(staff, view).expectStatus().isOk());
        // The map asks every five seconds.
        get(staff, "/tracking/latest").expectStatus().isOk();
        clock.advance(Duration.ofMinutes(11));
        get(staff, "/tracking/latest").expectStatus().isOk();

        List<Map<String, Object>> events = read(get(admin, "/audit-events"), "$.items[?(@.actorId == '" + staff.userId() + "' && @.staffName == 'Test Person')]");
        assertThat(events).extracting("action").containsExactlyInAnyOrder("ORGANIZATION_CREATED", "MAP_VIEWED", "MAP_VIEWED", "ALERTS_VIEWED",
                "FLEET_VIEWED", "GEOFENCES_VIEWED", "HISTORY_VIEWED", "TRIPS_VIEWED");
        assertThat(events).filteredOn("action", "HISTORY_VIEWED").extracting("purpose", "entityId")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("CUSTOMER_QUERY", truck.entityId()));
    }

    @Test
    void theLongestNameStopsNoStaff() {
        var admin = newOrganization();
        grant(admin);
        var part = "x".repeat(255);
        var id = UUID.randomUUID();
        identities.people.put(id, new IdentityProvider.Person(id, id + "@example.com", part + " " + part));
        get(new Session(admin.organizationId(), id, token(id, true, Set.<UUID>of())), "/alerts").expectStatus().isOk();

        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'ALERTS_VIEWED')].staffName"))
                .containsExactly(part + " " + part);
    }

    @Test
    void aGrantOpensNothingToAnyoneButStaffNorWhileSuspended() {
        var admin = newOrganization();
        var outsider = newOrganization();
        grant(admin);
        get(new Session(admin.organizationId(), outsider.userId(), outsider.token()), "/alerts").expectStatus().isForbidden();
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + admin.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
        get(staff(admin), "/alerts").expectStatus().isForbidden().expectBody()
                .jsonPath("$.detail").value(String.class, detail -> assertThat(detail).contains("suspended"));
        // Whoever has no grant does not learn that either.
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + outsider.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
        get(staff(outsider), "/alerts").expectStatus().isForbidden().expectBody()
                .jsonPath("$.detail").value(String.class, detail -> assertThat(detail).contains("Not a member"));

        asPlatformAdministrator(HttpMethod.DELETE, "/platform/organizations/" + admin.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[*].action")).as("nothing was seen")
                .containsExactly("ORGANIZATION_REACTIVATED", "ORGANIZATION_SUSPENDED", "SUPPORT_ACCESS_GRANTED", "INVITATION_ACCEPTED",
                        "ORGANIZATION_CREATED");
    }

    private List<String> views(Tracked truck) {
        var period = "from=" + clock.instant().minusSeconds(3600).truncatedTo(ChronoUnit.SECONDS) + "&to="
                + clock.instant().truncatedTo(ChronoUnit.SECONDS) + "&purpose=CUSTOMER_QUERY";
        return List.of("/tracking/latest", "/alerts", "/entities", "/sources", "/geofences", "/crossings",
                "/tracking/entities/" + truck.entityId() + "/history?" + period, "/reports/trips?entityId=" + truck.entityId() + "&" + period);
    }

    private void grant(Session admin) {
        post(admin, "/support-access", null).expectStatus().isNoContent();
    }

    private Session staff(Session customer) {
        return new Session(customer.organizationId(), PLATFORM_ADMINISTRATOR, token(PLATFORM_ADMINISTRATOR, true, Set.<UUID>of()));
    }
}
