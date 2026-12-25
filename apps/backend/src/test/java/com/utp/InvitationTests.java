package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Someone joins an organization only by accepting, and its administrator learns nothing about them before that. */
class InvitationTests extends HttpTest {

    /** Rui works for another organization, where they are known by their own name. */
    private record Rui(UUID id, String email, Session elsewhere) {
    }

    @Test
    void someoneWithAnAccountIsNoMemberUntilTheyAccept() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "ADMIN").expectStatus().isCreated();

        // Even if Keycloak said they belong to it.
        var early = new Session(admin.organizationId(), rui.id(), token(rui.id(), false, List.of(admin.organizationId())));
        get(early, "/entities").expectStatus().isForbidden();
        assertThat(identities.memberships.get(rui.id())).containsExactly(rui.elsewhere().organizationId());
        assertThat(identities.withSecondFactor).doesNotContain(rui.id());
        // They do not count as another administrator.
        send(admin, HttpMethod.DELETE, "/members/" + admin.userId(), null).expectStatus().isEqualTo(409);
        patch(admin, "/members/" + admin.userId(), Map.of("role", "VIEWER")).expectStatus().isEqualTo(409);

        accept(rui, admin).expectStatus().isNoContent();

        var joined = signIn(rui.email(), admin.organizationId());
        get(joined, "/members").expectStatus().isOk();
        assertThat(identities.withSecondFactor).contains(rui.id());
        send(joined, HttpMethod.DELETE, "/members/" + admin.userId(), null).expectStatus().isNoContent();
        get(rui.elsewhere(), "/entities").expectStatus().isOk();
    }

    @Test
    void anInvitedPersonGetsNoAlertEmails() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "MANAGER").expectStatus().isCreated();
        patch(admin, "/members/" + row(admin, rui.email()).get("userId"), Map.of("allEntities", true)).expectStatus().isNoContent();
        lowBattery(trackedVehicle(admin));
        assertThat(alertEmails(identities.find(admin.userId()).orElseThrow().email())).isEqualTo(1);
        assertThat(alertEmails(rui.email())).isZero();

        accept(rui, admin).expectStatus().isNoContent();
        clock.advance(Duration.ofMinutes(10));
        lowBattery(trackedVehicle(admin));
        assertThat(alertEmails(rui.email())).isEqualTo(1);
    }

    @Test
    void theAnswerDoesNotTellWhetherAnAddressHasAnAccount() {
        var admin = newOrganization();
        var rui = rui();
        var nobody = UUID.randomUUID() + "@example.com";

        assertThat(shape(invite(admin, nobody, "VIEWER"), nobody)).isEqualTo(shape(invite(admin, rui.email(), "VIEWER"), rui.email()));
        for (var address : List.of(rui.email(), nobody)) {
            var row = row(admin, address);
            assertThat(row).containsEntry("name", "Typed Name").containsEntry("email", address);
            // The identifier that other organizations know them by would tell too.
            assertThat(row.get("userId")).isNotEqualTo(identities.byEmail(address).orElseThrow().id().toString());
        }
        assertThat(withoutIdentity(row(admin, rui.email()))).isEqualTo(withoutIdentity(row(admin, nobody)));

        // Neither does changing the invitation, sending it again, or taking it back.
        for (var address : List.of(rui.email(), nobody)) {
            var path = "/members/" + row(admin, address).get("userId");
            patch(admin, path, Map.of("role", "ADMIN")).expectStatus().isNoContent();
            invite(admin, address, "MANAGER").expectStatus().isCreated();
            send(admin, HttpMethod.DELETE, path, null).expectStatus().isNoContent();
        }
        List<Map<String, Object>> events = read(get(admin, "/audit-events"), "$.items");
        assertThat(events).extracting(event -> event.get("action")).startsWith("INVITATION_WITHDRAWN", "MEMBER_INVITED", "MEMBER_CHANGED",
                "INVITATION_WITHDRAWN", "MEMBER_INVITED", "MEMBER_CHANGED", "MEMBER_INVITED", "MEMBER_INVITED");
        assertThat(events.toString()).doesNotContain(rui.id().toString());
    }

    @Test
    void refusalsAndFailuresDoNotTellEither() {
        var admin = newOrganization();
        var rui = rui();
        var nobody = UUID.randomUUID() + "@example.com";
        for (var name : List.of("<b>", "x".repeat(256), " ", "a\nb")) {
            for (var address : List.of(rui.email(), nobody)) {
                post(admin, "/members", invitation(address, "VIEWER", name)).expectStatus().isBadRequest();
                createOrganization(address, name).expectStatus().isBadRequest();
            }
        }
        // The mail server is down, whoever sends the email.
        identities.down = true;
        var unsent = shape(invite(admin, nobody, "VIEWER"), nobody);
        identities.down = false;
        mailbox.refused.add(rui.email());
        assertThat(shape(invite(admin, rui.email(), "VIEWER"), rui.email())).isEqualTo(unsent).startsWith("500");
        assertThat(members(admin)).hasSize(1);
        mailbox.refused.remove(rui.email());
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
    }

    @Test
    void someoneWithAnAccountIsAskedByEmail() {
        var admin = newOrganization();
        var rui = rui();
        String organization = read(patch(admin, "/organization", Map.of("name", "Transportes " + UUID.randomUUID())), "$.name");
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();

        var email = mailbox.to(rui.email()).getLast();
        assertThat(email.getSubject()).isEqualTo("Convite para uma organização no UTP");
        assertThat(email.getText()).contains(organization, "http://localhost:8080/?invitation=" + admin.organizationId())
                .doesNotContain("Typed");
        assertThat(identities.passwordLinks.get(rui.id())).doesNotContain(admin.organizationId().toString());

        assertThat(invitations(rui.elsewhere(), admin)).singleElement().satisfies(invitation -> assertThat(invitation)
                .containsEntry("organizationId", admin.organizationId().toString()).containsEntry("organizationName", organization)
                .containsEntry("role", "VIEWER"));
        // Nobody else sees or accepts it, with the same link.
        var stranger = newOrganization();
        assertThat(invitations(stranger, admin)).isEmpty();
        asPerson(stranger, HttpMethod.POST, admin).expectStatus().isNotFound();
        asPerson(stranger, HttpMethod.DELETE, admin).expectStatus().isNoContent();
        assertThat(invitations(rui.elsewhere(), admin)).hasSize(1);
        asPerson(stranger, HttpMethod.POST, new Session(UUID.randomUUID(), null, null)).expectStatus().isNotFound();
    }

    @Test
    void someoneWithoutAnAccountFollowsTheEmailThatSetsTheirPassword() {
        var admin = newOrganization();
        var email = UUID.randomUUID() + "@example.com";
        invite(admin, email, "ADMIN").expectStatus().isCreated();

        var lia = signIn(email, admin.organizationId());
        assertThat(identities.passwordLinks).hasEntrySatisfying(lia.userId(), link -> assertThat(link)
                .startsWith("http://localhost:8080/?invitation=" + admin.organizationId() + "&key="));
        assertThat(mailbox.to(email)).isEmpty();
        assertThat(identities.withSecondFactor).contains(lia.userId());
        // Also shown to someone who signs in without the link, who then has to answer.
        assertThat(invitations(lia, admin)).hasSize(1);
        get(lia, "/members").expectStatus().isForbidden();

        // The web app sends the key from the link without asking anything, perhaps twice.
        var key = key(lia);
        follow(lia, admin, key).expectStatus().isNoContent();
        follow(lia, admin, key).expectStatus().isNoContent();
        get(lia, "/members").expectStatus().isOk();
        assertThat(HttpTest.<List<?>>read(get(lia, "/me"), "$.invitations")).isEmpty();
    }

    /** The first organization's email may have been ignored on purpose, so using the second's must not answer both. */
    @Test
    void anAccountThatNobodyHasUsedIsAskedByEachOrganization() {
        var first = newOrganization();
        var second = newOrganization();
        var email = UUID.randomUUID() + "@example.com";
        invite(first, email, "VIEWER").expectStatus().isCreated();
        invite(second, email, "ADMIN").expectStatus().isCreated();
        var lia = signIn(email, second.organizationId());

        // No key, so that the second is not joined without being asked either.
        assertThat(identities.passwordLinks.get(lia.userId())).endsWith("?invitation=" + second.organizationId());
        assertThat(identities.withSecondFactor).doesNotContain(lia.userId());
        assertThat(invitations(lia, second)).hasSize(2);

        asPerson(lia, HttpMethod.POST, second).expectStatus().isNoContent();
        get(new Session(first.organizationId(), lia.userId(), lia.token()), "/entities").expectStatus().isForbidden();
        // Nor does the first learn what they do elsewhere.
        get(new Session(first.organizationId(), lia.userId(), token(lia.userId(), false, List.of(first.organizationId()))), "/entities");
        send(new Session(UUID.randomUUID(), lia.userId(), token(lia.userId(), false, List.of(first.organizationId()))), HttpMethod.GET,
                "/entities", null).expectStatus().isForbidden();
        assertThat(get(first, "/audit-events").expectBody(String.class).returnResult().getResponseBody()).doesNotContain(lia.userId().toString());
    }

    @Test
    void onlyTheLinkThatSetThePasswordAnswersForSomeone() {
        var first = newOrganization();
        var second = newOrganization();
        var email = UUID.randomUUID() + "@example.com";
        invite(first, email, "VIEWER").expectStatus().isCreated();
        var ignored = key(identities.byEmail(email).orElseThrow().id());
        invite(second, email, "VIEWER").expectStatus().isCreated();
        var lia = signIn(email, second.organizationId());

        // Anyone can send her a link to the first organization, but not its key.
        for (var guess : List.of("", UUID.randomUUID().toString(), second.organizationId().toString())) {
            follow(lia, first, guess).expectStatus().isEqualTo(409);
        }
        assertThat(get(lia, "/me?invitation=" + first.organizationId()).expectBody(String.class).returnResult().getResponseBody())
                .doesNotContain(ignored).doesNotContainIgnoringCase("key").doesNotContain("newAccount");

        // By now she has a password, so the first organization's next email is one that asks, and the old key is void.
        invite(first, email, "VIEWER").expectStatus().isCreated();
        assertThat(mailbox.to(email).getLast().getText()).contains("?invitation=" + first.organizationId()).doesNotContain("key=");
        follow(lia, first, ignored).expectStatus().isEqualTo(409);
        get(new Session(first.organizationId(), lia.userId(), lia.token()), "/entities").expectStatus().isForbidden();
        assertThat(row(first, email).get("invitedUntil")).isNotNull();

        asPerson(lia, HttpMethod.POST, first).expectStatus().isNoContent();
    }

    @Test
    void aNewPasswordLinkReplacesTheKeyWhichNobodyElseSees() {
        var admin = newOrganization();
        var email = UUID.randomUUID() + "@example.com";
        var answer = new StringBuilder(body(invite(admin, email, "VIEWER")));
        var person = identities.byEmail(email).orElseThrow().id();
        var old = key(person);
        answer.append(body(invite(admin, email, "VIEWER")));
        var key = key(person);
        assertThat(key).isNotEqualTo(old);

        answer.append(body(get(admin, "/members"))).append(body(get(admin, "/audit-events")))
                .append(body(asPlatformAdministrator(HttpMethod.GET, "/platform/organizations", null)));
        assertThat(answer.toString()).doesNotContain(old, key).doesNotContain("newAccount").doesNotContainIgnoringCase("invitationKey");

        var lia = signIn(email, admin.organizationId());
        follow(lia, admin, old).expectStatus().isEqualTo(409);
        // The key is worth nothing to anyone else.
        follow(newOrganization(), admin, key).expectStatus().isNotFound();
        follow(lia, admin, key).expectStatus().isNoContent();
    }

    /** They act for themselves here, not for UTP. */
    @Test
    void theLogNamesUtpsStaffOnlyOnceTheyHaveAccepted() {
        var admin = newOrganization();
        var rui = rui();
        var staff = new Session(null, rui.id(), token(rui.id(), true, List.of()));
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        asPerson(staff, HttpMethod.DELETE, admin).expectStatus().isNoContent();
        assertThat(lastEvent(admin)).containsEntry("action", "INVITATION_REFUSED").containsEntry("actorId", null)
                .containsEntry("staffName", null).containsEntry("memberName", null);

        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        asPerson(staff, HttpMethod.POST, admin).expectStatus().isNoContent();
        assertThat(lastEvent(admin)).containsEntry("action", "INVITATION_ACCEPTED").containsEntry("actorId", rui.id().toString())
                .containsEntry("staffName", "Test MANAGER").containsEntry("memberName", null);
    }

    @Test
    void whatWasChosenBeforeAcceptanceAppliesAfterIt() {
        var admin = newOrganization();
        var truck = vehicle(admin, "AAA-1");
        vehicle(admin, "AAA-2");
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        var path = "/members/" + row(admin, rui.email()).get("userId");
        patch(admin, path, Map.of("role", "MANAGER", "allEntities", false, "alertEmails", false)).expectStatus().isNoContent();
        send(admin, HttpMethod.PUT, path + "/entity-access", List.of(Map.of("entityId", truck))).expectStatus().isNoContent();
        // Sending the email again keeps them.
        invite(admin, rui.email(), "MANAGER").expectStatus().isCreated();

        accept(rui, admin).expectStatus().isNoContent();

        var joined = signIn(rui.email(), admin.organizationId());
        assertThat(HttpTest.<List<String>>read(get(joined, "/entities"), "$[*].id")).containsExactly(truck);
        assertThat(HttpTest.<Boolean>read(get(joined, "/my-settings"), "$.alertEmails")).isFalse();
        // From now on they are a member like any other, under their own name.
        assertThat(row(admin, rui.email())).containsEntry("userId", rui.id().toString()).containsEntry("name", "Test MANAGER")
                .containsEntry("role", "MANAGER").containsEntry("invitedUntil", null);
        get(admin, path + "/entity-access").expectStatus().isNotFound();
    }

    @Test
    void aWithdrawnInvitationCannotBeAccepted() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        send(newOrganization(), HttpMethod.DELETE, "/members/" + row(admin, rui.email()).get("userId"), null).expectStatus().isNotFound();
        send(admin, HttpMethod.DELETE, "/members/" + row(admin, rui.email()).get("userId"), null).expectStatus().isNoContent();

        assertThat(invitations(rui.elsewhere(), admin)).isEmpty();
        accept(rui, admin).expectStatus().isNotFound();
        assertThat(members(admin)).hasSize(1);

        // One created by an invitation belongs to the organization in Keycloak already.
        var email = UUID.randomUUID() + "@example.com";
        invite(admin, email, "VIEWER").expectStatus().isCreated();
        send(admin, HttpMethod.DELETE, "/members/" + row(admin, email).get("userId"), null).expectStatus().isNoContent();
        assertThat(identities.memberships.get(identities.byEmail(email).orElseThrow().id())).isEmpty();
    }

    @Test
    void anInvitationCanBeRefused() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();

        asPerson(rui.elsewhere(), HttpMethod.DELETE, admin).expectStatus().isNoContent();
        asPerson(rui.elsewhere(), HttpMethod.DELETE, admin).expectStatus().isNoContent();

        assertThat(members(admin)).hasSize(1);
        accept(rui, admin).expectStatus().isNotFound();
        List<Map<String, Object>> events = read(get(admin, "/audit-events"), "$.items");
        assertThat(events.getFirst()).containsEntry("action", "INVITATION_REFUSED").containsEntry("actorId", null);
        assertThat(events.get(1)).containsEntry("action", "MEMBER_INVITED");
        // It is no way for a member to leave.
        asPerson(admin, HttpMethod.DELETE, admin).expectStatus().isNoContent();
        get(admin, "/members").expectStatus().isOk();
    }

    @Test
    void invitingAgainSendsTheEmailAgainAndKeepsOneInvitation() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "ADMIN").expectStatus().isCreated();
        var before = mailbox.to(rui.email()).size();
        String id = read(invite(admin, rui.email().toUpperCase(), "VIEWER").expectStatus().isCreated(), "$.userId");

        assertThat(mailbox.to(rui.email().toUpperCase())).hasSize(1);
        assertThat(mailbox.to(rui.email())).hasSize(before);
        assertThat(members(admin)).hasSize(2);
        assertThat(row(admin, rui.email().toUpperCase())).containsEntry("userId", id).containsEntry("role", "VIEWER").containsEntry("allEntities", false);

        accept(rui, admin).expectStatus().isNoContent();
        accept(rui, admin).expectStatus().isNoContent();
        invite(admin, rui.email(), "ADMIN").expectStatus().isEqualTo(409);
        assertThat(row(admin, rui.email())).containsEntry("role", "VIEWER");
    }

    @Test
    void invitingTwiceAtOnceKeepsOneInvitation() throws Exception {
        var admin = newOrganization();
        var rui = rui();
        try (var threads = Executors.newFixedThreadPool(4)) {
            var requests = Stream.generate(() -> threads.submit(() -> invite(admin, rui.email(), "VIEWER")
                    .expectStatus().isCreated())).limit(4).toList();
            for (var request : requests) {
                request.get();
            }
        }
        assertThat(members(admin)).hasSize(2);
    }

    @Test
    void anInvitationExpiresAndIsForgotten() {
        var admin = newOrganization();
        patch(admin, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        assertThat(Instant.parse((String) row(admin, rui.email()).get("invitedUntil")))
                .isBetween(clock.instant().plus(Duration.ofDays(7)).minusSeconds(60), clock.instant().plus(Duration.ofDays(7)));

        clock.advance(Duration.ofDays(7).plusMinutes(1));
        assertThat(invitations(rui.elsewhere(), admin)).isEmpty();
        accept(rui, admin).expectStatus().isNotFound();
        runJob("RetentionJob.run");
        assertThat(members(admin)).hasSize(2);
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        assertThat(invitations(rui.elsewhere(), admin)).hasSize(1);

        clock.advance(Duration.ofDays(38));
        runJob("RetentionJob.run");
        assertThat(members(admin)).extracting(member -> member.get("userId")).containsExactly(admin.userId().toString());
    }

    @Test
    void aFirstAdministratorWithAnAccountIsAskedToo() {
        var rui = rui();
        var id = UUID.fromString(read(createOrganization(rui.email(), "Typed").expectStatus().isCreated(), "$.id"));
        var organization = new Session(id, null, null);
        assertThat(memberCount(id)).isZero();
        assertThat(identities.memberships.get(rui.id())).doesNotContain(id);
        assertThat(mailbox.to(rui.email()).getLast().getText()).contains("?invitation=" + id);

        accept(rui, organization).expectStatus().isNoContent();

        assertThat(memberCount(id)).isEqualTo(1);
        get(signIn(rui.email(), id), "/members").expectStatus().isOk();
        assertThat(identities.withSecondFactor).contains(rui.id());
    }

    @Test
    void staffCanInviteAnotherFirstAdministratorUntilOneHasAccepted() {
        var rui = rui();
        var id = UUID.fromString(read(createOrganization(rui.email(), "Typed").expectStatus().isCreated(), "$.id"));
        var organization = new Session(id, null, null);
        var path = "/platform/organizations/" + id + "/administrator";
        var email = UUID.randomUUID() + "@example.com";
        var lia = Map.of("email", email, "firstName", "Lia", "lastName", "Tembe");

        asPlatformAdministrator(HttpMethod.POST, path, lia).expectStatus().isNoContent();
        // Instead of the first, who may have been a mistake.
        accept(rui, organization).expectStatus().isNotFound();
        asPerson(signIn(email, id), HttpMethod.POST, organization).expectStatus().isNoContent();

        // From now on only the organization decides who joins (ADR-0020).
        asPlatformAdministrator(HttpMethod.POST, path, Map.of("email", rui.email(), "firstName", "R", "lastName", "S")).expectStatus().isEqualTo(409);
        assertThat(members(signIn(email, id))).hasSize(1);
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + UUID.randomUUID() + "/administrator", lia).expectStatus().isNotFound();
        send(signIn(email, id), HttpMethod.POST, path, lia).expectStatus().isForbidden();
    }

    @Test
    void anOrganizationWhoseAdministratorCannotBeAskedIsNotCreated() {
        var rui = rui();
        var before = Set.copyOf(identities.organizations.keySet());
        mailbox.refused.add(rui.email());
        createOrganization(rui.email(), "Typed").expectStatus().is5xxServerError();
        assertThat(identities.organizations.keySet()).isEqualTo(before);
    }

    @Test
    void anAcceptanceThatFailsHalfwayCanBeRepeated() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        identities.down = true;
        accept(rui, admin).expectStatus().is5xxServerError();
        identities.down = false;
        // Keycloak has added them, but the answer was lost.
        identities.afterAdding = () -> {
            throw new IllegalStateException("Timeout");
        };
        accept(rui, admin).expectStatus().is5xxServerError();
        assertThat(row(admin, rui.email()).get("invitedUntil")).isNotNull();
        get(signIn(rui.email(), admin.organizationId()), "/entities").expectStatus().isForbidden();
        identities.afterAdding = () -> { };

        accept(rui, admin).expectStatus().isNoContent();
        get(signIn(rui.email(), admin.organizationId()), "/entities").expectStatus().isOk();
    }

    @Test
    void anInvitationWithdrawnDuringItsAcceptanceIsWithdrawn() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        var path = "/members/" + row(admin, rui.email()).get("userId");
        identities.afterAdding = () -> send(admin, HttpMethod.DELETE, path, null).expectStatus().isNoContent();

        accept(rui, admin).expectStatus().isNotFound();

        assertThat(members(admin)).hasSize(1);
        assertThat(identities.memberships.get(rui.id())).doesNotContain(admin.organizationId());
    }

    @Test
    void someoneMadeAdministratorDuringTheirAcceptanceNeedsASecondFactorFirst() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        var path = "/members/" + row(admin, rui.email()).get("userId");
        identities.afterAdding = () -> patch(admin, path, Map.of("role", "ADMIN")).expectStatus().isNoContent();

        accept(rui, admin).expectStatus().isEqualTo(409);
        assertThat(row(admin, rui.email()).get("invitedUntil")).isNotNull();
        accept(rui, admin).expectStatus().isNoContent();
        assertThat(identities.withSecondFactor).contains(rui.id());
    }

    @Test
    void acceptingTwiceAtOnceJoinsOnce() throws Exception {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        var both = new CountDownLatch(2);
        identities.afterAdding = () -> {
            both.countDown();
            try {
                both.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> accept(rui, admin).expectStatus().isNoContent());
            var second = threads.submit(() -> accept(rui, admin).expectStatus().isNoContent());
            first.get();
            second.get();
        }
        assertThat(members(admin)).hasSize(2);
        assertThat(identities.memberships.get(rui.id())).contains(admin.organizationId());
    }

    @Test
    void changingTheEntitiesOfSomeoneWhoAcceptsMeanwhileSaysThatNothingChanged() throws Exception {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        var path = "/members/" + row(admin, rui.email()).get("userId") + "/entity-access";
        try (var threads = Executors.newFixedThreadPool(2);
                var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            // Another change of a member is under way, and these wait for it one after the other.
            statement.execute("SELECT id FROM organization WHERE id = '" + admin.organizationId() + "' FOR NO KEY UPDATE");
            var accepting = threads.submit(() -> accept(rui, admin).expectStatus().isNoContent());
            assertThatThrownBy(() -> accepting.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            var changing = threads.submit(() -> send(admin, HttpMethod.PUT, path, List.of()).expectStatus().isNotFound());
            assertThatThrownBy(() -> changing.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            connection.commit();
            accepting.get(10, TimeUnit.SECONDS);
            changing.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void someoneWhoWasRemovedHasToAcceptAgain() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        accept(rui, admin).expectStatus().isNoContent();
        var before = signIn(rui.email(), admin.organizationId());
        send(admin, HttpMethod.DELETE, "/members/" + rui.id(), null).expectStatus().isNoContent();

        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();

        // The token from before still names the organization.
        get(before, "/entities").expectStatus().isForbidden();
        assertThat(row(admin, rui.email())).containsEntry("name", "Typed Name");
    }

    @Test
    void theLogShowsNoNewNameOfSomeoneWhoWasRemovedUntilTheyAcceptAgain() {
        var admin = newOrganization();
        var rui = rui();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        accept(rui, admin).expectStatus().isNoContent();
        send(admin, HttpMethod.DELETE, "/members/" + rui.id(), null).expectStatus().isNoContent();
        identities.people.put(rui.id(), new IdentityProvider.Person(rui.id(), rui.email(), "New Name"));
        var renamed = signIn(rui.email(), rui.elsewhere().organizationId());

        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        asPerson(renamed, HttpMethod.DELETE, admin).expectStatus().isNoContent();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        send(admin, HttpMethod.DELETE, "/members/" + row(admin, rui.email()).get("userId"), null).expectStatus().isNoContent();
        invite(admin, rui.email(), "VIEWER").expectStatus().isCreated();
        assertThat(namesInLog(admin, rui.id())).containsExactly("Test MANAGER");
        assertThat(body(get(admin, "/audit-events"))).doesNotContain("New Name");

        asPerson(renamed, HttpMethod.POST, admin).expectStatus().isNoContent();
        assertThat(namesInLog(admin, rui.id())).containsExactly("New Name", "Test MANAGER");
    }

    private List<String> namesInLog(Session admin, UUID person) {
        return read(get(admin, "/audit-events"), "$.items[?(@.actorId == '" + person + "')].memberName");
    }

    /** Opens the link in the email that set the password: the web app sends its key. */
    private RestTestClient.ResponseSpec follow(Session person, Session organization, String key) {
        return send(HttpMethod.POST, "/invitations/" + organization.organizationId(), Map.of("key", key),
                headers -> headers.setBearerAuth(person.token()));
    }

    private String key(Session person) {
        return key(person.userId());
    }

    private String key(UUID person) {
        return identities.passwordLinks.get(person).replaceFirst(".*&key=", "");
    }

    private static String body(RestTestClient.ResponseSpec response) {
        return response.expectBody(String.class).returnResult().getResponseBody();
    }

    private Map<String, Object> lastEvent(Session admin) {
        return HttpTest.<List<Map<String, Object>>>read(get(admin, "/audit-events"), "$.items").getFirst();
    }

    private Rui rui() {
        var elsewhere = member(newOrganization(), "MANAGER", true);
        return new Rui(elsewhere.userId(), identities.find(elsewhere.userId()).orElseThrow().email(), elsewhere);
    }

    private RestTestClient.ResponseSpec invite(Session admin, String email, String role) {
        return post(admin, "/members", invitation(email, role, "Typed"));
    }

    private static Map<String, Object> invitation(String email, String role, String firstName) {
        return Map.of("email", email, "firstName", firstName, "lastName", "Name", "role", role, "allEntities", false);
    }

    private RestTestClient.ResponseSpec createOrganization(String email, String firstName) {
        return asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of("name", "Organization " + UUID.randomUUID(),
                "administrator", Map.of("email", email, "firstName", firstName, "lastName", "Name")));
    }

    private RestTestClient.ResponseSpec accept(Rui rui, Session organization) {
        return asPerson(rui.elsewhere(), HttpMethod.POST, organization);
    }

    private List<Map<String, Object>> invitations(Session person, Session organization) {
        return read(get(person, "/me?invitation=" + organization.organizationId()), "$.invitations");
    }

    private List<Map<String, Object>> members(Session admin) {
        return read(get(admin, "/members").expectStatus().isOk(), "$");
    }

    private Map<String, Object> row(Session admin, String email) {
        return members(admin).stream().filter(member -> email.equals(member.get("email"))).findFirst().orElseThrow();
    }

    private static Map<String, Object> withoutIdentity(Map<String, Object> row) {
        var rest = new HashMap<>(row);
        rest.keySet().removeAll(List.of("userId", "email", "invitedUntil"));
        return rest;
    }

    /** The status and body, without what differs between any two answers. */
    private static String shape(RestTestClient.ResponseSpec response, String email) {
        var result = response.expectBody().returnResult();
        return result.getStatus().value() + " " + new String(result.getResponseBody(), StandardCharsets.UTF_8).replace(email, "EMAIL")
                .replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "ID").replaceAll("\\d{4}-\\d\\d-\\d\\dT[^\"]*", "TIME");
    }

    private int memberCount(UUID organization) {
        return HttpTest.<List<Integer>>read(asPlatformAdministrator(HttpMethod.GET, "/platform/organizations", null),
                "$[?(@.id == '" + organization + "')].memberCount").getFirst();
    }

    private void lowBattery(Tracked truck) {
        report(truck.imei(), clock.instant().minusSeconds(10), -25.9, 32.6, Map.of("attributes", Map.of("batteryLevel", 5.0))).expectStatus().isNoContent();
        runJob("AlertEmails.send");
    }

    private long alertEmails(String address) {
        return mailbox.to(address).stream().filter(email -> email.getSubject().startsWith("Alerta")).count();
    }
}
