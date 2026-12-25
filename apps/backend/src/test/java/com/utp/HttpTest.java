package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import com.utp.organization.IdentityProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Runs the whole backend over HTTP against a real database, connected as the restricted application role. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(HttpTest.Outside.class)
abstract class HttpTest {

    // Started once and shared by every test class; Testcontainers removes it when the JVM exits.
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse(System.getProperty("postgis.image", "postgis/postgis:18-3.6"))
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("utp")
            .withUsername("utp_owner")
            .withPassword("utp_owner")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../../infrastructure/docker/postgres/00-roles.sql"),
                    "/docker-entrypoint-initdb.d/00-roles.sql");

    static final FakeTraccar TRACCAR = new FakeTraccar();
    // One of each for all that is started in this JVM, so that RestoreTests can start UTP again without losing them.
    static final FakeIdentityProvider IDENTITIES = new FakeIdentityProvider();
    static final MovableClock CLOCK = new MovableClock();
    static final Path REMOVALS;

    static {
        POSTGRES.start();
        try {
            REMOVALS = Files.createTempDirectory("utp-removals");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        LogWatch.attach();
        // Otherwise macOS may choose a port that another program uses on this address, which then gets the requests.
        registry.add("server.address", () -> "127.0.0.1");
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.password", () -> "utp_app");
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("utp.public-url", () -> "http://localhost:8080/");
        registry.add("UTP_TRACCAR_URL", TRACCAR::url);
        registry.add("UTP_TRACCAR_TOKEN", () -> FakeTraccar.TOKEN);
        registry.add("UTP_TRACCAR_TIMEOUT", () -> "1s");
        registry.add("utp.traccar.secret", () -> TRACCAR_SECRET);
        registry.add("UTP_REMOVALS_DIR", REMOVALS::toString);
        // Tests start scheduled work themselves.
        registry.add("utp.jobs.initial-delay", () -> "P1D");
        registry.add("utp.keycloak.client-secret", () -> "utp-backend");
    }

    /** Replaces what lies outside UTP. A token is simply its claims, so a test can sign in as anyone. */
    @TestConfiguration
    static class Outside {

        @Bean
        @Primary
        FakeIdentityProvider identities() {
            return IDENTITIES;
        }

        @Bean
        @Primary
        MovableClock movableClock() {
            return CLOCK;
        }

        @Bean
        @Primary
        Mailbox mailbox() {
            return new Mailbox();
        }

        @Bean
        JwtDecoder jwtDecoder(JsonMapper json) {
            return token -> {
                var claims = json.readValue(Base64.getUrlDecoder().decode(token), new TypeReference<Map<String, Object>>() { });
                return Jwt.withTokenValue(token).header("alg", "none").claims(all -> all.putAll(claims)).build();
            };
        }
    }

    @Autowired
    RestTestClient http;
    @Autowired
    FakeIdentityProvider identities;
    @Autowired
    Mailbox mailbox;
    @Autowired
    JsonMapper json;
    @Autowired
    MovableClock clock;

    @Autowired
    ScheduledAnnotationBeanPostProcessor scheduler;

    @BeforeEach
    void nothingPrivateWasLoggedBefore() {
        assertThat(LogWatch.takeFound()).as("private data in the log while UTP started, or after the test before this one").isEmpty();
    }

    @AfterEach
    void nothingPrivateWasLogged() {
        assertThat(LogWatch.takeFound()).as("coordinates, tokens or email addresses in the log").isEmpty();
    }

    @AfterEach
    void returnToThePresent() {
        clock.reset();
        identities.afterRename = () -> { };
        identities.afterAdding = () -> { };
        identities.down = false;
        TRACCAR.down = false;
        TRACCAR.failures.clear();
    }

    record Session(UUID organizationId, UUID userId, String token) {
    }

    /** Creates an organization the way a platform administrator does, and signs in as its administrator. */
    Session newOrganization() {
        var email = UUID.randomUUID() + "@example.com";
        var id = UUID.fromString(read(asPlatformAdministrator(HttpMethod.POST, "/platform/organizations", Map.of(
                "name", "Organization " + UUID.randomUUID(),
                "administrator", Map.of("email", email, "firstName", "Ana", "lastName", "Macuácua")))
                .expectStatus().isCreated(), "$.id"));
        return join(email, id);
    }

    Session signIn(String email, UUID organizationId) {
        var person = identities.byEmail(email).orElseThrow();
        identities.withoutPassword.remove(person.id());
        return new Session(organizationId, person.id(), token(person.id(), false, identities.memberships.getOrDefault(person.id(), Set.of())));
    }

    RestTestClient.ResponseSpec asPlatformAdministrator(HttpMethod method, String path, Object body) {
        return send(method, path, body, headers -> headers.setBearerAuth(token(PLATFORM_ADMINISTRATOR, true, Set.of())));
    }

    Session member(Session admin, String role, boolean allEntities) {
        var email = UUID.randomUUID() + "@example.com";
        post(admin, "/members", Map.of("email", email, "firstName", "Test", "lastName", role, "role", role,
                "allEntities", allEntities)).expectStatus().isCreated();
        return join(email, admin.organizationId());
    }

    /** Follows the invitation. */
    Session join(String email, UUID organizationId) {
        var before = signIn(email, organizationId);
        asPerson(before, HttpMethod.POST, before).expectStatus().isNoContent();
        // The token from before does not name the organization if the person had an account already.
        return signIn(email, organizationId);
    }

    /** Accepts (POST) or refuses (DELETE) an invitation to an organization. */
    RestTestClient.ResponseSpec asPerson(Session person, HttpMethod answer, Session organization) {
        return send(answer, "/invitations/" + organization.organizationId(), null, headers -> headers.setBearerAuth(person.token()));
    }

    static final String TRACCAR_SECRET = "test-secret";

    /** A vehicle or asset with a tracker assigned to it since long ago. */
    record Tracked(String entityId, String sourceId, String imei) {
    }

    Tracked trackedVehicle(Session session) {
        return track(session, vehicle(session, "P" + ThreadLocalRandom.current().nextInt(1_000_000)));
    }

    Tracked track(Session session, String entityId) {
        var imei = imei();
        String source = read(post(session, "/sources", Map.of("externalId", imei)).expectStatus().isCreated(), "$.id");
        assign(session, source, entityId, clock.instant().minus(Duration.ofDays(60)).toString()).expectStatus().isCreated();
        return new Tracked(entityId, source, imei);
    }

    /** Sends a position the way Traccar does. The attributes replace or add to an ordinary moving vehicle's. */
    RestTestClient.ResponseSpec report(String imei, Instant at, double latitude, double longitude, Map<String, Object> overrides) {
        var position = new HashMap<String, Object>(Map.of("id", 0, "fixTime", at.toString(), "valid", true,
                "latitude", latitude, "longitude", longitude, "altitude", 10.0, "speed", 20.0, "course", 90.0, "accuracy", 8.0));
        position.put("serverTime", clock.instant().toString());
        position.put("attributes", Map.of("ignition", true, "batteryLevel", 77.0));
        position.putAll(overrides);
        return http.post().uri("/internal/ingest/traccar").header("X-Traccar-Secret", TRACCAR_SECRET)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("position", position, "device", Map.of("id", 1, "uniqueId", imei))).exchange();
    }

    void report(Tracked tracked, Instant at, double latitude, double longitude) {
        report(tracked.imei(), at, latitude, longitude, Map.of()).expectStatus().isNoContent();
    }

    RestTestClient.ResponseSpec history(Session session, String entityId, Instant from, Instant to, String purpose) {
        return get(session, "/tracking/entities/" + entityId + "/history?from=" + from + "&to=" + to
                + (purpose == null ? "" : "&purpose=" + purpose));
    }

    /** A circle of 1 km around latitude -25.9, longitude 32.6. */
    static Map<String, Object> geofenceBody(String name, Tracked linked) {
        return new HashMap<>(Map.of("name", name, "circle", Map.of("center", point(-25.9, 32.6), "radiusMeters", 1000),
                "active", true, "entityIds", linked == null ? List.of() : List.of(linked.entityId())));
    }

    static Map<String, Double> point(double latitude, double longitude) {
        return Map.of("latitude", latitude, "longitude", longitude);
    }

    String geofence(Session session, String name, Tracked linked) {
        return read(post(session, "/geofences", geofenceBody(name, linked)).expectStatus().isCreated(), "$.id");
    }

    /** Newest first, as "EXITED 2026-12-24T10:00:00Z". */
    List<String> crossings(Session session) {
        List<Map<String, String>> items = read(get(session, "/crossings").expectStatus().isOk(), "$.items");
        return items.stream().map(crossing -> crossing.get("transition") + " " + crossing.get("occurredAt")).toList();
    }

    /** Newest first. */
    List<Map<String, Object>> alerts(Session session) {
        return read(get(session, "/alerts").expectStatus().isOk(), "$.items");
    }

    /** Runs one scheduled method now, instead of waiting for it. */
    void runJob(String classAndMethod) {
        scheduler.getScheduledTasks().stream().map(ScheduledTask::getTask)
                .filter(task -> task.toString().endsWith("." + classAndMethod)).findFirst().orElseThrow().getRunnable().run();
    }

    /** @return what one logger, or all of them with the root's name, logged meanwhile */
    static List<ILoggingEvent> logged(String name, Runnable work) {
        var log = new ListAppender<ILoggingEvent>();
        log.start();
        var logger = (Logger) LoggerFactory.getLogger(name);
        logger.addAppender(log);
        try {
            work.run();
        } finally {
            logger.detachAppender(log);
        }
        return log.list;
    }

    /**
     * Sends a refused email whose transaction then loses its connection, so that it cannot be rolled back.
     * @return the failures that Spring then logs itself, with everything they say
     */
    List<String> failuresThatCannotBeUndone(Runnable sending) {
        var owner = JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        mailbox.beforeRefusal = () -> owner.sql("""
                SELECT pg_terminate_backend(pid, 5000) FROM pg_stat_activity
                WHERE datname = current_database() AND usename = 'utp_app' AND state = 'idle in transaction'
                """).query(Boolean.class).list();
        try {
            return logged(TransactionTemplate.class.getName(), sending).stream().map(line -> line.getThrowableProxy().getMessage()).toList();
        } finally {
            mailbox.beforeRefusal = () -> { };
        }
    }

    static final UUID PLATFORM_ADMINISTRATOR = UUID.randomUUID();

    RestTestClient.ResponseSpec get(Session session, String path) {
        return send(session, HttpMethod.GET, path, null);
    }

    RestTestClient.ResponseSpec post(Session session, String path, Object body) {
        return send(session, HttpMethod.POST, path, body);
    }

    RestTestClient.ResponseSpec patch(Session session, String path, Object body) {
        return send(session, HttpMethod.PATCH, path, body);
    }

    String vehicle(Session session, String plate) {
        return read(post(session, "/entities", Map.of("name", "Vehicle " + plate, "vehicle", Map.of("plate", plate)))
                .expectStatus().isCreated(), "$.id");
    }

    String asset(Session session, String name) {
        return read(post(session, "/entities", Map.of("name", name)).expectStatus().isCreated(), "$.id");
    }

    String tracker(Session session) {
        return read(post(session, "/sources", Map.of("externalId", imei(), "model", "FMC130")).expectStatus().isCreated(), "$.id");
    }

    static String imei() {
        return "35" + ThreadLocalRandom.current().nextLong(1_000_000_000_000L, 10_000_000_000_000L);
    }

    RestTestClient.ResponseSpec assign(Session session, String tracker, String entity, String from) {
        return post(session, "/sources/" + tracker + "/assignments",
                from == null ? Map.of("entityId", entity) : Map.of("entityId", entity, "from", from));
    }

    RestTestClient.ResponseSpec send(Session session, HttpMethod method, String path, Object body) {
        return send(method, path, body, headers -> {
            headers.setBearerAuth(session.token());
            headers.set("X-Organization-Id", session.organizationId().toString());
        });
    }

    RestTestClient.ResponseSpec send(HttpMethod method, String path, Object body, Consumer<HttpHeaders> headers) {
        var request = http.method(method).uri(URI.create("/api/v1" + path)).headers(headers);
        return body == null ? request.exchange() : request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    String token(UUID userId, boolean platformAdministrator, Collection<UUID> organizations) {
        var claim = new HashMap<String, Object>();
        organizations.forEach(id -> claim.put("alias-" + id, Map.of("id", id.toString())));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(Map.of(
                "sub", userId.toString(), "name", identities.find(userId).map(IdentityProvider.Person::name).orElse("Test Person"), "utp_organizations", List.of(claim),
                "realm_access", Map.of("roles", platformAdministrator ? List.of("platform-admin") : List.of()))));
    }

    /** Reads one value from a response; a list or object comes back as it is. */
    static <T> T read(RestTestClient.ResponseSpec response, String path) {
        return JsonPath.read(new String(response.expectBody().returnResult().getResponseBody(), StandardCharsets.UTF_8), path);
    }
}
