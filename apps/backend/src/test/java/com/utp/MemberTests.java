package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.utp.organization.Role;
import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class MemberTests extends HttpTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate transactions;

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
        var generator = asset(manager, "Gerador");
        post(manager, "/entities/" + generator + "/archive", null).expectStatus().isOk();
        post(operator, "/entities/" + generator + "/unarchive", null).expectStatus().isForbidden();
        post(manager, "/entities/" + generator + "/unarchive", null).expectStatus().isOk();
        post(viewer, "/sources", Map.of("externalId", imei())).expectStatus().isForbidden();
        post(manager, "/entities", truck).expectStatus().isCreated();
        get(manager, "/organization").expectStatus().isOk();
        get(viewer, "/organization").expectStatus().isForbidden();
    }

    @Test
    void onlyAdministratorsManageMembers() {
        var admin = newOrganization();
        var someone = member(admin, "VIEWER", false);
        var path = "/members/" + someone.userId();

        for (var role : List.of("MANAGER", "OPERATOR", "VIEWER")) {
            var member = member(admin, role, true);
            post(member, "/members", Map.of("email", "x@example.com", "firstName", "X", "lastName", "Y", "role", "ADMIN",
                    "allEntities", false))
                    .expectStatus().isForbidden();
            patch(member, "/members/" + member.userId(), Map.of("role", "ADMIN")).expectStatus().isForbidden();
            send(member, HttpMethod.DELETE, path, null).expectStatus().isForbidden();
            get(member, path + "/entity-access").expectStatus().isForbidden();
            send(member, HttpMethod.PUT, path + "/entity-access", List.of()).expectStatus().isForbidden();
        }
        assertThat(HttpTest.<List<String>>read(get(admin, "/members"), "$[?(@.role == 'ADMIN')].userId"))
                .containsExactly(admin.userId().toString());
        get(someone, "/entities").expectStatus().isOk();
    }

    @Test
    void aFormerMemberKeepsTheirNameInTheAuditLog() {
        var admin = newOrganization();
        var truck = vehicle(admin, "AAA-1");
        var manager = member(admin, "MANAGER", true);
        history(manager, truck, clock.instant().minusSeconds(60), clock.instant(), "DRIVER_CONDUCT").expectStatus().isOk();
        send(admin, HttpMethod.DELETE, "/members/" + manager.userId(), null).expectStatus().isNoContent();
        // Their account is deleted too.
        identities.people.remove(manager.userId());

        List<Map<String, Object>> events = read(get(admin, "/audit-events"), "$.items");
        assertThat(events).filteredOn("actorId", manager.userId().toString()).extracting("action", "memberName", "staffName")
                .containsExactly(tuple("HISTORY_VIEWED", "Test MANAGER", null), tuple("INVITATION_ACCEPTED", "Test MANAGER", null));
        assertThat(events).filteredOn("action", "MEMBER_REMOVED").extracting("memberName").containsExactly("Ana Macuácua");
        assertThat(events).filteredOn("action", "ORGANIZATION_CREATED").extracting("memberName", "staffName")
                .containsExactly(tuple(null, "Test Person"));
    }

    @Test
    void aMemberWhoAlsoWorksForUtpIsNamedAsAMember() {
        var admin = newOrganization();
        var both = new Session(admin.organizationId(), admin.userId(), token(admin.userId(), true, List.of(admin.organizationId())));
        asset(both, "Gerador");

        assertThat(HttpTest.<List<Map<String, Object>>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'ENTITY_CREATED')]"))
                .extracting("memberName", "staffName").containsExactly(tuple("Ana Macuácua", null));
    }

    @Test
    void theLongestNameStopsNobody() {
        var admin = newOrganization();
        var email = UUID.randomUUID() + "@example.com";
        var part = "x".repeat(255);
        post(admin, "/members", Map.of("email", email, "firstName", part, "lastName", part, "role", "MANAGER", "allEntities", true))
                .expectStatus().isCreated();
        asset(join(email, admin.organizationId()), "Gerador");

        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'ENTITY_CREATED')].memberName"))
                .containsExactly(part + " " + part);
    }

    // A quarantined position may belong to an entity they cannot see.
    @Test
    void aLimitedManagerSeesNoQuarantineCounts() {
        var admin = newOrganization();
        report(trackedVehicle(admin).imei(), clock.instant(), 0, 0, Map.of("valid", false)).expectStatus().isNoContent();

        assertThat(HttpTest.<List<?>>read(get(member(admin, "MANAGER", true), "/tracking/quarantine"), "$")).hasSize(1);
        assertThat(HttpTest.<List<?>>read(get(member(admin, "MANAGER", false), "/tracking/quarantine"), "$")).isEmpty();
    }

    @Test
    void someoneWhoIsNoLongerAdministratorSeesOnlyWhatTheyAreGiven() {
        var admin = newOrganization();
        vehicle(admin, "AAA-1");
        var second = member(admin, "ADMIN", false);
        var third = member(admin, "ADMIN", false);
        assertThat(HttpTest.<List<?>>read(get(second, "/entities"), "$")).hasSize(1);

        patch(admin, "/members/" + second.userId(), Map.of("role", "MANAGER")).expectStatus().isNoContent();
        patch(admin, "/members/" + third.userId(), Map.of("role", "MANAGER", "allEntities", true)).expectStatus().isNoContent();
        assertThat(HttpTest.<List<?>>read(get(second, "/entities"), "$")).isEmpty();
        assertThat(HttpTest.<List<?>>read(get(third, "/entities"), "$")).hasSize(1);

        // Any other change of role leaves it as it was.
        patch(admin, "/members/" + third.userId(), Map.of("role", "VIEWER")).expectStatus().isNoContent();
        assertThat(HttpTest.<List<?>>read(get(third, "/entities"), "$")).hasSize(1);
    }

    /** The open transaction stands for another administrator's request that has not committed yet. */
    @Test
    void savingOtherSettingsDoesNotUndoADemotion() throws Exception {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var saving = Tenant.callAs(admin.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("UPDATE member SET role = 'OPERATOR' WHERE user_id = ?").param(manager.userId()).update();
                var request = thread.submit(() -> send(manager, HttpMethod.PUT, "/my-settings", Map.of("alertEmails", false))
                        .expectStatus().isNoContent());
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            saving.get(10, TimeUnit.SECONDS);
        }
        post(manager, "/entities", Map.of("name", "x")).expectStatus().isForbidden();
        assertThat(HttpTest.<Boolean>read(get(manager, "/my-settings"), "$.alertEmails")).isFalse();
    }

    /** The open transaction stands for another administrator's promotion that has not committed yet. */
    @Test
    void twoChangesAtOnceRunOneAfterTheOther() throws Exception {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var changing = Tenant.callAs(admin.organizationId(), () -> transactions.execute(status -> {
                lockOrganization(admin);
                jdbc.sql("UPDATE member SET role = 'ADMIN' WHERE user_id = ?").param(manager.userId()).update();
                var request = thread.submit(() -> patch(admin, "/members/" + manager.userId(), Map.of("allEntities", false))
                        .expectStatus().isNoContent());
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            changing.get(10, TimeUnit.SECONDS);
        }
        // An administrator sees everything, whatever was asked while they became one.
        assertThat(HttpTest.<List<Boolean>>read(get(admin, "/members"), "$[?(@.userId == '" + manager.userId() + "')].allEntities"))
                .containsExactly(true);
    }

    @Test
    void aRemovalThatWaitsWhileTheMemberBecomesTheOnlyAdministratorIsRefused() throws Exception {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var removing = Tenant.callAs(admin.organizationId(), () -> transactions.execute(status -> {
                lockOrganization(admin);
                jdbc.sql("UPDATE member SET role = 'ADMIN', all_entities = true WHERE user_id = ?").param(manager.userId()).update();
                jdbc.sql("UPDATE member SET role = 'MANAGER' WHERE user_id = ?").param(admin.userId()).update();
                var request = thread.submit(() -> send(admin, HttpMethod.DELETE, "/members/" + manager.userId(), null)
                        .expectStatus().isEqualTo(409));
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            removing.get(10, TimeUnit.SECONDS);
        }
        assertThat(HttpTest.<List<String>>read(get(manager, "/members"), "$[?(@.role == 'ADMIN')].userId"))
                .containsExactly(manager.userId().toString());
    }

    /** What every change of who is an administrator takes first. */
    private void lockOrganization(Session admin) {
        jdbc.sql("SELECT id FROM organization WHERE id = ? FOR NO KEY UPDATE").param(admin.organizationId()).query(UUID.class).single();
    }

    // The table of specification §7.
    @Test
    void theRolesHaveThePermissionsOfTheSpecification() {
        var all = Set.of("organization:read", "organization:update", "members:manage", "fleet:read", "fleet:manage",
                "tracking:read", "tracking:read_history", "geofence:read", "geofence:manage", "alerts:read",
                "alerts:manage", "reports:read", "reports:export", "audit:read", "privacy:manage");
        var manager = new HashSet<>(all);
        manager.removeAll(Set.of("members:manage", "organization:update", "privacy:manage", "audit:read"));

        assertThat(Role.values()).containsExactly(Role.ADMIN, Role.MANAGER, Role.OPERATOR, Role.VIEWER);
        assertThat(Role.ADMIN.permissions()).isEqualTo(all);
        assertThat(Role.MANAGER.permissions()).isEqualTo(manager);
        assertThat(Role.OPERATOR.permissions()).containsExactlyInAnyOrder("fleet:read", "tracking:read", "geofence:read",
                "alerts:read", "alerts:manage");
        assertThat(Role.VIEWER.permissions()).containsExactlyInAnyOrder("fleet:read", "tracking:read");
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
        post(manager, "/entities/" + hidden + "/unarchive", null).expectStatus().isNotFound();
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
        get(admin, "/members/" + other.userId() + "/entity-access").expectStatus().isNotFound();
        get(admin, "/members/" + admin.userId() + "/entity-access").expectStatus().isOk();
        assertThat(HttpTest.<List<String>>read(get(admin, "/members"), "$[*].userId")).containsExactly(admin.userId().toString());
        get(admin, "/entities/" + UUID.randomUUID()).expectStatus().isNotFound();
    }

    private void allow(Session admin, Session member, Map<String, String> access) {
        send(admin, HttpMethod.PUT, "/members/" + member.userId() + "/entity-access", List.of(access))
                .expectStatus().isNoContent();
    }
}
