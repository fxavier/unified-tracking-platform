package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/** The only test that talks to a real Keycloak: it proves that the realm file and the adapter fit together. */
@Testcontainers
class KeycloakTests extends HttpTest {

    static final Network NETWORK = Network.newNetwork();

    @Container
    static final GenericContainer<?> MAIL = new GenericContainer<>("axllent/mailpit:v1.27")
            .withNetwork(NETWORK).withNetworkAliases("mail").withExposedPorts(8025);

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.4")
            .withNetwork(NETWORK)
            .withCopyFileToContainer(MountableFile.forHostPath("../../infrastructure/docker/keycloak/utp-realm.json"),
                    "/opt/keycloak/data/import/utp-realm.json")
            .withCommand("start-dev", "--import-realm")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/utp").forPort(8080).withStartupTimeout(java.time.Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        registry.add("utp.keycloak.url", () -> "http://localhost:" + KEYCLOAK.getMappedPort(8080));
    }

    @Autowired
    @Qualifier("keycloakIdentityProvider")
    IdentityProvider keycloak;

    @Test
    void createsAnOrganizationAndInvitesItsAdministrator() {
        var organization = keycloak.createOrganization("Transportes Ana");
        var ana = keycloak.addToOrganization(organization, "ana@example.com", "Ana", "Macuácua");
        keycloak.requireSecondFactor(ana);

        assertThat(keycloak.find(ana)).hasValueSatisfying(person -> {
            assertThat(person.email()).isEqualTo("ana@example.com");
            assertThat(person.name()).isEqualTo("Ana Macuácua");
        });
        assertThat(keycloak.members(organization)).extracting(IdentityProvider.Person::id).containsExactly(ana);
        assertThat(keycloak.addToOrganization(organization, "ana@example.com", "Ana", "Macuácua")).isEqualTo(ana);
        assertThat(RestClient.create("http://localhost:" + MAIL.getMappedPort(8025)).get().uri("/api/v1/messages")
                .retrieve().body(String.class)).contains("ana@example.com");

        keycloak.removeFromOrganization(organization, ana);
        keycloak.removeFromOrganization(organization, ana);
        keycloak.deleteOrganization(organization);
        assertThat(keycloak.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void renamesAnOrganizationAndFreesItsName() {
        var organization = keycloak.createOrganization("Before");
        var ana = keycloak.addToOrganization(organization, "rename@example.com", "Ana", "Macuácua");
        var alias = inKeycloak(organization).get("alias");

        keycloak.renameOrganization(organization, "After");
        keycloak.renameOrganization(organization, "After");

        // The alias is the key of the claim that tokens carry.
        assertThat(inKeycloak(organization)).containsEntry("name", "After").containsEntry("alias", alias)
                .containsEntry("enabled", true);
        assertThat(keycloak.members(organization)).extracting(IdentityProvider.Person::id).containsExactly(ana);
        assertThat(keycloak.createOrganization("Before")).isNotEqualTo(organization);
    }

    @Test
    void refusesANameThatAnotherOrganizationHas() {
        keycloak.createOrganization("Taken");
        var organization = keycloak.createOrganization("Free");

        assertThatThrownBy(() -> keycloak.createOrganization("Taken")).isInstanceOfSatisfying(ResponseStatusException.class,
                refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> keycloak.renameOrganization(organization, "Taken")).isInstanceOfSatisfying(ResponseStatusException.class,
                refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(inKeycloak(organization)).containsEntry("name", "Free");
    }

    private static Map<String, Object> inKeycloak(UUID organization) {
        var http = RestClient.create("http://localhost:" + KEYCLOAK.getMappedPort(8080));
        var json = new ParameterizedTypeReference<Map<String, Object>>() { };
        var token = http.post().uri("/realms/utp/protocol/openid-connect/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=client_credentials&client_id=utp-backend&client_secret=utp-backend").retrieve().body(json);
        return http.get().uri("/admin/realms/utp/organizations/{id}", organization)
                .headers(headers -> headers.setBearerAuth((String) token.get("access_token"))).retrieve().body(json);
    }
}
