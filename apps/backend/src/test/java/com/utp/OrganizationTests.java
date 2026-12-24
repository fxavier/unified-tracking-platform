package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class OrganizationTests extends HttpTest {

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
        var ana = signIn(email, second);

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
                .containsExactly("ORGANIZATION_CREATED");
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
