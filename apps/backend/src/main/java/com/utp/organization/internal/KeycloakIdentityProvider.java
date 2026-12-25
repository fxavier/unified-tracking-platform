package com.utp.organization.internal;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.utp.organization.IdentityProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@Component
class KeycloakIdentityProvider implements IdentityProvider {

    private static final String SET_PASSWORD = "UPDATE_PASSWORD";

    private record Token(String access_token) {
    }

    private record User(UUID id, String email, String firstName, String lastName, List<String> requiredActions) {

        Person toPerson() {
            return new Person(id, email, firstName + " " + lastName);
        }
    }

    private record Credential(String type) {
    }

    private final RestClient http;
    private final String url;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    KeycloakIdentityProvider(@Value("${utp.keycloak.url}") String url, @Value("${utp.keycloak.realm}") String realm,
            @Value("${utp.keycloak.client-id}") String clientId,
            @Value("${utp.keycloak.client-secret}") String clientSecret) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.url = url;
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Override
    public UUID createOrganization(String name) {
        try {
            // The alias must be unique and is never shown.
            var alias = UUID.randomUUID().toString();
            return createdId(admin().post().uri("/organizations").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("name", name, "alias", alias, "enabled", true)).retrieve().toBodilessEntity());
        } catch (HttpClientErrorException.Conflict e) {
            throw nameTaken();
        }
    }

    @Override
    public void renameOrganization(UUID organizationId, String name) {
        var admin = admin();
        // Keycloak replaces the whole organization and refuses another alias, so send back everything it returned.
        var organization = admin.get().uri("/organizations/{id}", organizationId).retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() { });
        organization.put("name", name);
        try {
            admin.put().uri("/organizations/{id}", organizationId).contentType(MediaType.APPLICATION_JSON).body(organization)
                    .retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            throw nameTaken();
        }
    }

    @Override
    public void deleteOrganization(UUID organizationId) {
        admin().delete().uri("/organizations/{id}", organizationId).retrieve().toBodilessEntity();
    }

    @Override
    public Account account(String email, String firstName, String lastName) {
        var admin = admin();
        return existing(admin, email).orElseGet(() -> {
            try {
                return new Account(createdId(admin.post().uri("/users").contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("username", email, "email", email, "firstName", firstName, "lastName", lastName,
                                "enabled", true, "requiredActions", List.of(SET_PASSWORD)))
                        .retrieve().toBodilessEntity()), true, true);
            } catch (HttpClientErrorException.Conflict e) {
                // Another organization invited the same person at this moment.
                return existing(admin, email).orElseThrow(() -> e);
            }
        });
    }

    private static Optional<Account> existing(RestClient admin, String email) {
        return Arrays.stream(admin.get().uri("/users?email={email}&exact=true", email).retrieve().body(User[].class))
                .map(user -> new Account(user.id(), false, user.requiredActions().contains(SET_PASSWORD))).findFirst();
    }

    @Override
    public void sendPasswordLink(UUID userId, String continueTo) {
        admin().put().uri("/users/{id}/execute-actions-email?client_id=utp-web&lifespan={seconds}&redirect_uri={url}", userId,
                        Invitations.VALID_FOR.toSeconds(), continueTo)
                .contentType(MediaType.APPLICATION_JSON).body(List.of(SET_PASSWORD)).retrieve().toBodilessEntity();
    }

    @Override
    public void addToOrganization(UUID organizationId, UUID userId) {
        try {
            admin().post().uri("/organizations/{id}/members", organizationId).contentType(MediaType.APPLICATION_JSON)
                    .body(userId.toString()).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            // Already belongs to the organization, which is what was asked for.
        }
    }

    @Override
    public void removeFromOrganization(UUID organizationId, UUID userId) {
        try {
            admin().delete().uri("/organizations/{id}/members/{user}", organizationId, userId).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            // Already gone.
        }
    }

    @Override
    public void requireSecondFactor(UUID userId) {
        var admin = admin();
        var credentials = admin.get().uri("/users/{id}/credentials", userId).retrieve().body(Credential[].class);
        if (Arrays.stream(credentials).anyMatch(credential -> "otp".equals(credential.type()))) {
            return;
        }
        // Keycloak replaces the whole user, so send back everything it returned.
        var user = admin.get().uri("/users/{id}", userId).retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() { });
        var actions = new LinkedHashSet<Object>((Collection<?>) user.getOrDefault("requiredActions", List.of()));
        if (actions.add("CONFIGURE_TOTP")) {
            user.put("requiredActions", actions);
            admin.put().uri("/users/{id}", userId).contentType(MediaType.APPLICATION_JSON).body(user)
                    .retrieve().toBodilessEntity();
        }
    }

    @Override
    public void endAllSessions() {
        admin().post().uri("/logout-all").retrieve().toBodilessEntity();
    }

    @Override
    public List<Person> members(UUID organizationId) {
        // ponytail: one page of 1000. Organizations have tens of members.
        var members = admin().get().uri("/organizations/{id}/members?max=1000", organizationId).retrieve().body(User[].class);
        return Arrays.stream(members).map(User::toPerson).toList();
    }

    @Override
    public Optional<Person> find(UUID userId) {
        try {
            return Optional.of(admin().get().uri("/users/{id}", userId).retrieve().body(User.class).toPerson());
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    // ponytail: a new token per operation. These calls are rare; cache it if that changes.
    private RestClient admin() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        var token = http.post().uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Token.class);
        return http.mutate().baseUrl(url + "/admin/realms/" + realm)
                .defaultHeaders(headers -> headers.setBearerAuth(token.access_token())).build();
    }

    private static ResponseStatusException nameTaken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "An organization with this name already exists");
    }

    private static UUID createdId(ResponseEntity<Void> response) {
        var location = response.getHeaders().getLocation().getPath();
        return UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
    }
}
