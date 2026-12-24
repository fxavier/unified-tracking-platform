package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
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
}
