package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class MemberTests extends HttpTest {

    @Test
    void eachRoleCanDoOnlyWhatItAllows() {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        var operator = member(admin, "OPERATOR", true);
        var viewer = member(admin, "VIEWER", true);
        var truck = Map.of("name", "Truck", "vehicle", Map.of("plate", "AAA-1"));

        for (var reader : List.of(manager, operator, viewer)) {
            get(reader, "/entities").expectStatus().isOk();
            get(reader, "/members").expectStatus().isForbidden();
            get(reader, "/audit-events").expectStatus().isForbidden();
            patch(reader, "/organization", Map.of("name", "Mine")).expectStatus().isForbidden();
        }
        post(operator, "/entities", truck).expectStatus().isForbidden();
        post(viewer, "/sources", Map.of("externalId", imei())).expectStatus().isForbidden();
        post(manager, "/entities", truck).expectStatus().isCreated();
        get(manager, "/organization").expectStatus().isOk();
        get(viewer, "/organization").expectStatus().isForbidden();
    }

    @Test
    void aLimitedMemberSeesOnlyTheirEntities() {
        var admin = newOrganization();
        var mine = vehicle(admin, "AAA-1");
        var hidden = vehicle(admin, "AAA-2");
        var myTracker = tracker(admin);
        var hiddenTracker = tracker(admin);
        assign(admin, myTracker, mine, null);
        assign(admin, hiddenTracker, hidden, null);
        var viewer = member(admin, "VIEWER", false);
        assertThat(HttpTest.<List<?>>read(get(viewer, "/entities"), "$")).isEmpty();

        allow(admin, viewer, Map.of("entityId", mine));

        assertThat(HttpTest.<List<String>>read(get(viewer, "/entities"), "$[*].id")).containsExactly(mine);
        assertThat(HttpTest.<List<String>>read(get(viewer, "/sources"), "$[*].id")).containsExactly(myTracker);
        get(viewer, "/entities/" + mine).expectStatus().isOk();
        get(viewer, "/entities/" + hidden).expectStatus().isNotFound();
        get(viewer, "/sources/" + hiddenTracker + "/assignments").expectStatus().isNotFound();
    }

    @Test
    void aLimitedManagerCannotChangeWhatTheyCannotSee() {
        var admin = newOrganization();
        var hidden = vehicle(admin, "AAA-1");
        var tracker = tracker(admin);
        assign(admin, tracker, hidden, null);
        var manager = member(admin, "MANAGER", false);

        send(manager, HttpMethod.PUT, "/entities/" + hidden, Map.of("name", "x", "vehicle", Map.of("plate", "x")))
                .expectStatus().isNotFound();
        post(manager, "/entities/" + hidden + "/archive", null).expectStatus().isNotFound();
        post(manager, "/sources/" + tracker + "/revoke", null).expectStatus().isNotFound();
        assign(manager, tracker(admin), hidden, null).expectStatus().isNotFound();

        var own = vehicle(manager, "AAA-2");
        get(manager, "/entities/" + own).expectStatus().isOk();
    }

    @Test
    void accessCanExpire() {
        var admin = newOrganization();
        var truck = vehicle(admin, "AAA-1");
        var viewer = member(admin, "VIEWER", false);
        allow(admin, viewer, Map.of("entityId", truck, "expiresAt", clock.instant().plus(Duration.ofHours(1)).toString()));

        get(viewer, "/entities/" + truck).expectStatus().isOk();
        clock.advance(Duration.ofMinutes(61));
        get(viewer, "/entities/" + truck).expectStatus().isNotFound();
    }

    @Test
    void aRemovedMemberLosesAccessImmediately() {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        get(manager, "/entities").expectStatus().isOk();

        send(admin, HttpMethod.DELETE, "/members/" + manager.userId(), null).expectStatus().isNoContent();

        get(manager, "/entities").expectStatus().isForbidden();
    }

    @Test
    void anOrganizationAlwaysKeepsAnAdministrator() {
        var admin = newOrganization();
        var self = "/members/" + admin.userId();
        send(admin, HttpMethod.DELETE, self, null).expectStatus().isEqualTo(409);
        patch(admin, self, Map.of("role", "VIEWER")).expectStatus().isEqualTo(409);

        var second = member(admin, "VIEWER", false);
        patch(admin, "/members/" + second.userId(), Map.of("role", "ADMIN")).expectStatus().isNoContent();
        assertThat(identities.withSecondFactor).contains(second.userId());
        send(second, HttpMethod.DELETE, self, null).expectStatus().isNoContent();
    }

    @Test
    void membersOfOtherOrganizationsAreOutOfReach() {
        var admin = newOrganization();
        var other = newOrganization();

        patch(admin, "/members/" + other.userId(), Map.of("role", "VIEWER")).expectStatus().isNotFound();
        send(admin, HttpMethod.DELETE, "/members/" + other.userId(), null).expectStatus().isNotFound();
        send(admin, HttpMethod.PUT, "/members/" + other.userId() + "/entity-access", List.of()).expectStatus().isNotFound();
        assertThat(HttpTest.<List<String>>read(get(admin, "/members"), "$[*].userId")).containsExactly(admin.userId().toString());
        get(admin, "/entities/" + UUID.randomUUID()).expectStatus().isNotFound();
    }

    private void allow(Session admin, Session member, Map<String, String> access) {
        send(admin, HttpMethod.PUT, "/members/" + member.userId() + "/entity-access", List.of(access))
                .expectStatus().isNoContent();
    }
}
