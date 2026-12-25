package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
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
    void createsAnAccountThatNeedsAPasswordAndAddsItToAnOrganization() {
        var organization = keycloak.createOrganization("Transportes Ana");
        var account = keycloak.account("ana@example.com", "Ana", "Macuácua");
        var ana = account.id();
        assertThat(account).isEqualTo(new IdentityProvider.Account(ana, true, true));
        assertThat(keycloak.members(organization)).isEmpty();
        keycloak.addToOrganization(organization, ana);
        keycloak.addToOrganization(organization, ana);
        keycloak.requireSecondFactor(ana);

        assertThat(keycloak.find(ana)).hasValueSatisfying(person -> {
            assertThat(person.email()).isEqualTo("ana@example.com");
            assertThat(person.name()).isEqualTo("Ana Macuácua");
        });
        assertThat(keycloak.members(organization)).extracting(IdentityProvider.Person::id).containsExactly(ana);

        keycloak.removeFromOrganization(organization, ana);
        keycloak.removeFromOrganization(organization, ana);
        keycloak.deleteOrganization(organization);
        assertThat(keycloak.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void findsAnAccountWithoutChangingIt() {
        var ana = keycloak.account("find@example.com", "Ana", "Macuácua").id();

        assertThat(keycloak.account("Find@Example.com", "Outro", "Nome")).isEqualTo(new IdentityProvider.Account(ana, false, true));
        assertThat(keycloak.find(ana)).hasValueSatisfying(person -> assertThat(person.name()).isEqualTo("Ana Macuácua"));

        usePassword(ana);
        assertThat(keycloak.account("find@example.com", "Ana", "Macuácua")).isEqualTo(new IdentityProvider.Account(ana, false, false));
    }

    @Test
    void sendsALinkInPortugueseThatSetsAPasswordAndEndsInTheWebApp() {
        var ana = keycloak.account("link@example.com", "Ana", "Macuácua").id();

        var address = "http://localhost:8080/?invitation=" + UUID.randomUUID() + "&key=" + UUID.randomUUID();
        keycloak.sendPasswordLink(ana, address);

        var mailbox = RestClient.create("http://localhost:" + MAIL.getMappedPort(8025));
        String id = JsonPath.read(mailbox.get().uri("/api/v1/search?query={query}", "to:link@example.com").retrieve().body(String.class),
                "$.messages[0].ID");
        String text = JsonPath.read(mailbox.get().uri("/api/v1/message/{id}", id).retrieve().body(String.class), "$.Text");
        assertThat(text).contains("Atualizar Palavra-passe").contains("7 dias");
        // The token in the link holds, among other things, where it ends.
        var token = text.replaceFirst("(?s).*key=[^.]+\\.([^.]+)\\..*", "$1");
        assertThat(new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8))
                .contains(address);
    }

    /** Otherwise someone could take the address of another person, and with it their invitations. */
    @Test
    void peopleCannotChangeTheirOwnEmail() {
        var ana = keycloak.account("own@example.com", "Ana", "Macuácua").id();
        usePassword(ana);
        var http = RestClient.create("http://localhost:" + KEYCLOAK.getMappedPort(8080) + "/realms/utp");
        var json = new ParameterizedTypeReference<Map<String, Object>>() { };
        var token = (String) http.post().uri("/protocol/openid-connect/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=password&client_id=admin-cli&scope=openid&username=own@example.com&password=secret").retrieve().body(json)
                .get("access_token");
        var account = http.get().uri("/account/").accept(MediaType.APPLICATION_JSON).headers(headers -> headers.setBearerAuth(token))
                .retrieve().body(json);
        account.remove("userProfileMetadata");
        account.putAll(Map.of("email", "taken@example.com", "username", "taken@example.com", "firstName", "Changed"));
        http.post().uri("/account/").contentType(MediaType.APPLICATION_JSON).headers(headers -> headers.setBearerAuth(token))
                .body(account).retrieve().toBodilessEntity();

        // The name shows that the request itself worked.
        assertThat(admin().get().uri("/users/{id}", ana).retrieve().body(json)).containsEntry("firstName", "Changed")
                .containsEntry("email", "own@example.com").containsEntry("username", "own@example.com");
    }

    @Test
    void endsTheSessionsOfEverybody() {
        usePassword(keycloak.account("session@example.com", "Ana", "Macuácua").id());
        var http = RestClient.builder().baseUrl("http://localhost:" + KEYCLOAK.getMappedPort(8080) + "/realms/utp/protocol/openid-connect/token")
                .defaultHeader("Content-Type", MediaType.APPLICATION_FORM_URLENCODED_VALUE).build();
        String signedIn = http.post().body("grant_type=password&client_id=admin-cli&username=session@example.com&password=secret").retrieve().body(String.class);
        String refresh = JsonPath.read(signedIn, "$.refresh_token");
        refresh = JsonPath.read(http.post().body("grant_type=refresh_token&client_id=admin-cli&refresh_token=" + refresh).retrieve().body(String.class), "$.refresh_token");

        keycloak.endAllSessions();

        var ended = "grant_type=refresh_token&client_id=admin-cli&refresh_token=" + refresh;
        assertThatThrownBy(() -> http.post().body(ended).retrieve().body(String.class)).isInstanceOf(HttpClientErrorException.BadRequest.class);
    }

    /** The audit log takes the name from here. Signs in as the web app does, step by step. */
    @Test
    void theWebAppsTokenCarriesThePersonsName() throws Exception {
        usePassword(keycloak.account("name@example.com", "Ana", "Macuácua").id());
        var realm = "http://localhost:" + KEYCLOAK.getMappedPort(8080) + "/realms/utp/protocol/openid-connect";
        var verifier = "v".repeat(43);
        var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var http = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build())).build();

        var page = http.get().uri(realm + "/auth?client_id=utp-web&response_type=code&redirect_uri={address}&scope={scope}"
                        + "&code_challenge_method=S256&code_challenge={challenge}",
                "http://localhost:8080/", "openid profile email organization:*", challenge).retrieve().toEntity(String.class);
        var form = page.getBody().replaceFirst("(?s).*<form[^>]* action=\"([^\"]+)\".*", "$1").replace("&amp;", "&");
        var cookies = page.getHeaders().get("Set-Cookie").stream().map(cookie -> cookie.split(";")[0]).collect(Collectors.joining("; "));
        var signedIn = http.post().uri(URI.create(form)).header("Cookie", cookies).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("username=name@example.com&password=secret").retrieve().toBodilessEntity();
        var code = signedIn.getHeaders().getLocation().getQuery().replaceFirst(".*\\bcode=([^&]+).*", "$1");
        var tokens = http.post().uri(realm + "/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=authorization_code&client_id=utp-web&redirect_uri=http://localhost:8080/&code_verifier=" + verifier
                        + "&code=" + code).retrieve().body(String.class);

        String claims = JsonPath.<String>read(tokens, "$.access_token").split("\\.")[1];
        assertThat(JsonPath.<String>read(new String(Base64.getUrlDecoder().decode(claims), StandardCharsets.UTF_8), "$.name"))
                .isEqualTo("Ana Macuácua");
    }

    /** UTP refuses these itself. If only Keycloak did, a refusal would tell that the address has no account yet. */
    @Test
    void acceptsEveryNameThatUtpAccepts() {
        var everyCharacter = "A" + IntStream.rangeClosed(' ', 'ſ').mapToObj(Character::toString)
                .filter(character -> character.matches(IdentityProvider.PERSON_NAME)).collect(Collectors.joining()) + "A";
        assertThat(everyCharacter).contains("'", "-", ".", "ç", "é").hasSizeGreaterThan(255);
        for (var name : List.of("x".repeat(255), everyCharacter.substring(0, 200), "A" + everyCharacter.substring(200))) {
            assertThat(name).matches(IdentityProvider.PERSON_NAME);
            assertThat(keycloak.account(UUID.randomUUID() + "@example.com", name, name).created()).as(name).isTrue();
        }
        for (var symbol : "<>&\"$%!#?§;*~/\\|^=[]{}()\u0007\n\u0085\u2028".split("")) {
            assertThat("A" + symbol).doesNotMatch(IdentityProvider.PERSON_NAME);
            assertThatThrownBy(() -> keycloak.account(UUID.randomUUID() + "@example.com", "A" + symbol, "B")).as(symbol)
                    .isInstanceOf(HttpClientErrorException.BadRequest.class);
        }
    }

    @Test
    void renamesAnOrganizationAndFreesItsName() {
        var organization = keycloak.createOrganization("Before");
        var ana = keycloak.account("rename@example.com", "Ana", "Macuácua").id();
        keycloak.addToOrganization(organization, ana);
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

    /** What is left of an account once the person has followed the link. */
    private static void usePassword(UUID person) {
        admin().put().uri("/users/{id}/reset-password", person).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("type", "password", "value", "secret", "temporary", false)).retrieve().toBodilessEntity();
        var user = admin().get().uri("/users/{id}", person).retrieve().body(new ParameterizedTypeReference<Map<String, Object>>() { });
        user.put("requiredActions", List.of());
        admin().put().uri("/users/{id}", person).contentType(MediaType.APPLICATION_JSON).body(user).retrieve().toBodilessEntity();
    }

    private static Map<String, Object> inKeycloak(UUID organization) {
        return admin().get().uri("/organizations/{id}", organization).retrieve().body(new ParameterizedTypeReference<>() { });
    }

    private static RestClient admin() {
        var url = "http://localhost:" + KEYCLOAK.getMappedPort(8080);
        var token = RestClient.create(url).post().uri("/realms/utp/protocol/openid-connect/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=client_credentials&client_id=utp-backend&client_secret=utp-backend").retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() { });
        return RestClient.builder().baseUrl(url + "/admin/realms/utp")
                .defaultHeaders(headers -> headers.setBearerAuth((String) token.get("access_token"))).build();
    }
}
