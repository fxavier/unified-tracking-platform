package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

class OrganizationTests extends HttpTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate transactions;

    @Test
    void aNewAdministratorSeesTheirOwnOrganization() {
        var ana = newOrganization();

        get(ana, "/organization").expectStatus().isOk().expectBody()
                .jsonPath("$.id").isEqualTo(ana.organizationId().toString())
                .jsonPath("$.timeZone").isEqualTo("Africa/Maputo")
                .jsonPath("$.retentionDays").isEqualTo(90);
        assertThat(identities.withSecondFactor).contains(ana.userId());
    }

    @Test
    void anAdministratorChangesTheOrganization() {
        var ana = newOrganization();

        patch(ana, "/organization", Map.of("name", "Transportes Ana", "timeZone", "Europe/Lisbon", "retentionDays", 30))
                .expectStatus().isOk();
        get(ana, "/organization").expectBody()
                .jsonPath("$.name").isEqualTo("Transportes Ana")
                .jsonPath("$.timeZone").isEqualTo("Europe/Lisbon")
                .jsonPath("$.retentionDays").isEqualTo(30);

        patch(ana, "/organization", Map.of("retentionDays", 29)).expectStatus().isBadRequest();
        patch(ana, "/organization", Map.of("timeZone", "Africa/Atlantis")).expectStatus().isBadRequest();
        // Keycloak refuses a blank name as one that already exists.
        patch(ana, "/organization", Map.of("name", " ")).expectStatus().isBadRequest();
    }

    @Test
    void renamingAnOrganizationFreesItsOldName() {
        var ana = newOrganization();
        var before = name(ana);
        var after = "Renamed " + UUID.randomUUID();

        patch(ana, "/organization", Map.of("name", after)).expectStatus().isOk();

        // The token from before the rename still works.
        assertThat(name(ana)).isEqualTo(after);
        assertThat(identities.organizations).containsEntry(ana.organizationId(), after);
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of("name", before, "administrator",
                Map.of("email", UUID.randomUUID() + "@example.com", "firstName", "Rui", "lastName", "Macuácua")))
                .expectStatus().isCreated();
    }

    @Test
    void aNameThatAnotherOrganizationHasIsRefusedAndNothingChanges() {
        var ana = newOrganization();
        var before = name(ana);

        patch(ana, "/organization", Map.of("name", name(newOrganization()), "timeZone", "Europe/Lisbon"))
                .expectStatus().isEqualTo(409).expectBody()
                .jsonPath("$.detail").isEqualTo("An organization with this name already exists");

        get(ana, "/organization").expectBody().jsonPath("$.name").isEqualTo(before)
                .jsonPath("$.timeZone").isEqualTo("Africa/Maputo");
        assertThat(identities.organizations).containsEntry(ana.organizationId(), before);
    }

    @Test
    void aRenameThatUtpCannotStoreIsUndoneInKeycloak() {
        var ana = newOrganization();
        var before = name(ana);

        // PostgreSQL refuses this character, which stands for any failure of the database.
        patch(ana, "/organization", Map.of("name", "Broken \0 " + UUID.randomUUID())).expectStatus().is5xxServerError();

        assertThat(name(ana)).isEqualTo(before);
        assertThat(identities.organizations).containsEntry(ana.organizationId(), before);
    }

    @Test
    void aRenameThatUtpStoredWithoutConfirmationKeepsTheNewNameOnBothSides() {
        var ana = newOrganization();
        var after = "Renamed " + UUID.randomUUID();
        var renamed = new AtomicBoolean();
        identities.afterRename = () -> {
            identities.afterRename = () -> { };
            renamed.set(true);
        };
        // As when the connection drops after PostgreSQL has committed.
        var manager = (ConfigurableTransactionManager) transactions.getTransactionManager();
        var listeners = List.copyOf(manager.getTransactionExecutionListeners());
        manager.addListener(new TransactionExecutionListener() {
            @Override
            public void afterCommit(TransactionExecution transaction, Throwable failure) {
                if (renamed.getAndSet(false)) {
                    throw new TransactionSystemException("The commit was not confirmed");
                }
            }
        });
        try {
            patch(ana, "/organization", Map.of("name", after)).expectStatus().is5xxServerError();
        } finally {
            manager.setTransactionExecutionListeners(listeners);
        }

        assertThat(name(ana)).isEqualTo(after);
        assertThat(identities.organizations).containsEntry(ana.organizationId(), after);
    }

    @Test
    void aSlowRenameDoesNotHoldUpTheSettingsOfOthers() {
        var ana = newOrganization();
        var other = newOrganization();
        var othersName = name(other);
        var saved = new AtomicBoolean();
        try (var thread = Executors.newSingleThreadExecutor()) {
            identities.afterRename = () -> {
                identities.afterRename = () -> { };
                var saving = thread.submit(() -> patch(other, "/organization", Map.of("name", othersName, "retentionDays", 30))
                        .expectStatus().isOk());
                try {
                    saving.get(5, TimeUnit.SECONDS);
                    saved.set(true);
                } catch (Exception e) {
                    // Asserted below, because here it would only fail the rename.
                }
            };
            patch(ana, "/organization", Map.of("name", "Renamed " + UUID.randomUUID())).expectStatus().isOk();
        }
        assertThat(saved).isTrue();
    }

    @Test
    void aRenameWhoseAnswerWasLostSucceedsWhenItIsTriedAgain() {
        var ana = newOrganization();
        var before = name(ana);
        var after = "Renamed " + UUID.randomUUID();

        // Keycloak renamed it, but neither that answer nor any later one arrives.
        identities.afterRename = () -> {
            identities.organizations.put(ana.organizationId(), after);
            throw new ResourceAccessException("Keycloak does not answer");
        };
        patch(ana, "/organization", Map.of("name", after)).expectStatus().is5xxServerError();
        assertThat(name(ana)).isEqualTo(before);

        identities.afterRename = () -> { };
        patch(ana, "/organization", Map.of("name", after)).expectStatus().isOk();
        assertThat(name(ana)).isEqualTo(after);
        assertThat(identities.organizations).containsEntry(ana.organizationId(), after);
    }

    @Test
    void twoRenamesAtOnceLeaveTheSameNameOnBothSides() throws Exception {
        var ana = newOrganization();
        var firstIsRenaming = new CountDownLatch(1);
        var secondHadItsChance = new CountDownLatch(1);
        identities.afterRename = () -> {
            identities.afterRename = () -> { };
            firstIsRenaming.countDown();
            try {
                secondHadItsChance.await(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> patch(ana, "/organization", Map.of("name", "First " + UUID.randomUUID()))
                    .expectStatus().isOk());
            assertThat(firstIsRenaming.await(10, TimeUnit.SECONDS)).isTrue();
            var second = threads.submit(() -> {
                patch(ana, "/organization", Map.of("name", "Second " + UUID.randomUUID())).expectStatus().isOk();
                secondHadItsChance.countDown();
            });
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(identities.organizations).containsEntry(ana.organizationId(), name(ana));
    }

    /** The open transaction stands for a rename that has not committed yet. */
    @Test
    void savingOtherSettingsDoesNotUndoARename() throws Exception {
        var ana = newOrganization();
        var after = "Renamed " + UUID.randomUUID();
        try (var thread = Executors.newSingleThreadExecutor()) {
            var saving = Tenant.callAs(ana.organizationId(), () -> transactions.execute(status -> {
                jdbc.sql("UPDATE organization SET name = ? WHERE id = ?").params(after, ana.organizationId()).update();
                var request = thread.submit(() -> patch(ana, "/organization", Map.of("timeZone", "Europe/Lisbon"))
                        .expectStatus().isOk());
                assertThatThrownBy(() -> request.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return request;
            }));
            saving.get(10, TimeUnit.SECONDS);
        }
        assertThat(name(ana)).isEqualTo(after);
    }

    // The web app always sends the name along.
    @Test
    void otherSettingsAreSavedWhileKeycloakIsDown() {
        var ana = newOrganization();
        identities.afterRename = () -> {
            throw new ResourceAccessException("Keycloak does not answer");
        };

        patch(ana, "/organization", Map.of("timeZone", "Europe/Lisbon")).expectStatus().isOk();
        patch(ana, "/organization", Map.of("name", name(ana), "retentionDays", 30)).expectStatus().isOk();
    }

    private String name(Session session) {
        return read(get(session, "/organization").expectStatus().isOk(), "$.name");
    }

    // The browser cannot show times in a zone it does not know, and the whole web app would fail.
    @Test
    void aTimeZoneIsARegionOrUtc() {
        var ana = newOrganization();

        for (var unknown : List.of("GMT+2", "+02:00", "UTC+2", "EST5EDT", "Z")) {
            patch(ana, "/organization", Map.of("timeZone", unknown)).expectStatus().isBadRequest();
            asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of("name", "Zone " + UUID.randomUUID(),
                    "timeZone", unknown, "administrator", Map.of("email", UUID.randomUUID() + "@example.com", "firstName", "Ana",
                            "lastName", "Macuácua"))).expectStatus().isBadRequest();
        }
        get(ana, "/organization").expectBody().jsonPath("$.timeZone").isEqualTo("Africa/Maputo");
        patch(ana, "/organization", Map.of("timeZone", "UTC")).expectStatus().isOk();
    }

    @Test
    void aPersonInSeveralOrganizationsChoosesOne() {
        var first = newOrganization();
        var email = identities.find(first.userId()).orElseThrow().email();
        var second = UUID.fromString(read(asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of(
                "name", "Second " + UUID.randomUUID(), "timeZone", "Europe/Lisbon",
                "administrator", Map.of("email", email, "firstName", "Ana", "lastName", "Macuácua"))), "$.id"));
        var ana = join(email, second);

        assertThat(HttpTest.<List<String>>read(get(ana, "/me"), "$.organizations[*].id"))
                .containsExactlyInAnyOrder(first.organizationId().toString(), second.toString());
        get(ana, "/organization").expectBody().jsonPath("$.id").isEqualTo(second.toString());
        send(HttpMethod.GET, "/organization", null, headers -> headers.setBearerAuth(ana.token()))
                .expectStatus().isBadRequest();
    }

    @Test
    void choosingAnotherOrganizationIsRefusedAndAudited() {
        var ana = newOrganization();
        var other = newOrganization();

        get(new Session(other.organizationId(), ana.userId(), ana.token()), "/organization").expectStatus().isForbidden();

        assertThat(HttpTest.<List<String>>read(get(ana, "/audit-events"), "$.items[*].action"))
                .contains("ORGANIZATION_ACCESS_REFUSED");
        assertThat(HttpTest.<List<String>>read(get(other, "/audit-events"), "$.items[*].action"))
                .containsExactly("INVITATION_ACCEPTED", "ORGANIZATION_CREATED");
    }

    // Keycloak may still assert membership for a few minutes after UTP has removed the person.
    @Test
    void aTokenAloneDoesNotGiveAccess() {
        var ana = newOrganization();
        var stranger = UUID.randomUUID();

        get(new Session(ana.organizationId(), stranger, token(stranger, false, Set.of(ana.organizationId()))), "/organization")
                .expectStatus().isForbidden();
    }

    @Test
    void onlyPlatformAdministratorsManageOrganizations() {
        var ana = newOrganization();

        get(ana, "/platform/organizations").expectStatus().isForbidden();
        asPlatformAdministrator(HttpMethod.GET, "/platform/organizations", null).expectStatus().isOk();
        asPlatformAdministrator(HttpMethod.GET, "/organization", null).expectStatus().isForbidden();
        http.get().uri("/api/v1/me").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void anInvalidRequestCreatesNothing() {
        var before = Set.copyOf(identities.organizations.keySet());

        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of("name", "x".repeat(200), "timeZone",
                "Africa/Maputo", "administrator", Map.of("email", "not-an-email", "firstName", "A", "lastName", "B")))
                .expectStatus().isBadRequest();

        assertThat(identities.organizations.keySet()).isEqualTo(before);
    }
}
