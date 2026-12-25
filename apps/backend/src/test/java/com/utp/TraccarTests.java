package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.MountableFile;

/** The only test that talks to a real Traccar: it proves that FakeTraccar behaves as Traccar does. */
@org.testcontainers.junit.jupiter.Testcontainers
class TraccarTests extends HttpTest {

    /** What Traccar forwarded, by tracker. The first of each is refused, so that Traccar tries again. None of it reaches UTP by itself, so everything needs recovering. */
    static final Map<String, List<String>> FORWARDED = new ConcurrentHashMap<>();

    static final HttpServer LISTENER = listen();

    @Container
    static final GenericContainer<?> REAL = new GenericContainer<>("traccar/traccar:6.16")
            .withCopyFileToContainer(MountableFile.forHostPath("../../infrastructure/docker/traccar/traccar.xml"),
                    "/opt/traccar/conf/traccar.xml")
            .withEnv("CONFIG_USE_ENVIRONMENT_VARIABLES", "true")
            .withEnv("FORWARD_URL", "http://host.testcontainers.internal:" + LISTENER.getAddress().getPort())
            .withAccessToHost(true)
            .withExposedPorts(8082, 5055)
            .waitingFor(Wait.forHttp("/api/server").forPort(8082).withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    // Set directly, which wins over the variables that HttpTest sets.
    static void traccar(DynamicPropertyRegistry registry) {
        registry.add("utp.traccar.url", () -> "http://localhost:" + REAL.getMappedPort(8082));
        registry.add("utp.traccar.token", () -> "utp-traccar-service-token");
    }

    @Autowired
    JdbcClient jdbc;

    @Test
    void registersTrackersRecoversTheirPositionsAndErasesThem() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var daysAgo = now.minus(Duration.ofDays(6));
        assertThat(send(truck, now)).isEqualTo(HttpStatus.BAD_REQUEST);

        runJob("TraccarSync.registerTrackers");
        assertThat(send(truck, now)).isEqualTo(HttpStatus.OK);
        assertThat(send(truck, daysAgo)).isEqualTo(HttpStatus.OK);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            // As after an outage, however recently another test succeeded.
            jdbc.sql("DELETE FROM reconciliation").update();
            runJob("TraccarSync.reconcile");
            assertThat(recorded(admin, truck, now)).containsExactly(now.toString());
            assertThat(recorded(admin, truck, daysAgo)).containsExactly(daysAgo.toString());
        });

        // Its clock runs ahead.
        var fast = now.plus(Duration.ofHours(3));
        assertThat(send(truck, fast)).isEqualTo(HttpStatus.OK);
        // Traccar keeps nothing from more than a day ahead, so TraccarErasure need not look there.
        send(truck, now.plus(Duration.ofDays(2)));
        assertThat(send(truck, fast.plusSeconds(1))).isEqualTo(HttpStatus.OK);
        await().untilAsserted(() -> assertThat(inTraccar(truck, "fixTime")).containsExactly(daysAgo, now, fast, fast.plusSeconds(1)));
        post(admin, "/entities/" + truck.entityId() + "/erasure", java.util.Map.of()).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");
        assertThat(inTraccar(truck, "fixTime")).isEmpty();
        assertThat(HttpTest.<Object>read(get(admin, "/erasures"), "$[0].completedAt")).isNotNull();
        runJob("TraccarSync.reconcile");
        assertThat(recorded(admin, truck, now)).isEmpty();
    }

    @Test
    void aTrackerWithoutASatelliteFixRepeatsTheOldPlaceUnderANewServerTime() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        runJob("TraccarSync.registerTrackers");
        var fix = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1));
        assertThat(send(truck, fix)).isEqualTo(HttpStatus.OK);
        await().untilAsserted(() -> assertThat(forwarded(truck)).hasSize(2));
        assertThat(serverTime(forwarded(truck).getLast())).as("when it tries again").isEqualTo(serverTime(forwarded(truck).getFirst()));
        var before = Instant.now();
        assertThat(sendWithoutFix(truck)).isEqualTo(HttpStatus.OK);
        await().untilAsserted(() -> assertThat(forwarded(truck)).hasSize(3));

        var withoutFix = forwarded(truck).getLast();
        assertThat(OffsetDateTime.parse(JsonPath.read(withoutFix, "$.position.fixTime")).toInstant()).isEqualTo(fix);
        assertThat(JsonPath.<Double>read(withoutFix, "$.position.latitude")).isEqualTo(-25.9);
        assertThat(JsonPath.<Boolean>read(withoutFix, "$.position.valid")).as("as the old one was").isTrue();
        assertThat(JsonPath.<Map<String, Object>>read(withoutFix, "$.position")).doesNotContainKey("outdated");
        assertThat(serverTime(withoutFix)).isBetween(before.minusSeconds(5), Instant.now().plusSeconds(5));

        forwarded(truck).forEach(message -> http.post().uri("/internal/ingest/traccar").header("X-Traccar-Secret", TRACCAR_SECRET)
                .contentType(MediaType.APPLICATION_JSON).body(message).exchange().expectStatus().isNoContent());
        var latest = HttpTest.<Map<String, String>>read(get(admin, "/tracking/latest"), "$.positions[0]['recordedAt', 'lastReportedAt']");
        assertThat(Instant.parse(latest.get("recordedAt"))).isEqualTo(fix);
        assertThat(Instant.parse(latest.get("lastReportedAt"))).isEqualTo(serverTime(withoutFix));
        await().untilAsserted(() -> assertThat(inTraccar(truck, "serverTime")).as("read through its API")
                .containsExactlyInAnyOrder(serverTime(forwarded(truck).getFirst()), serverTime(withoutFix)));
    }

    /** A tracker forgets what was confirmed. What Traccar only had in memory would be lost when it restarts. */
    @Test
    void confirmsAPositionOnlyOnceItIsStored() {
        var truck = trackedVehicle(newOrganization());
        runJob("TraccarSync.registerTrackers");
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        assertThat(send(truck, now)).isEqualTo(HttpStatus.OK);
        assertThat(inTraccar(truck, "fixTime")).containsExactly(now);
    }

    private static HttpServer listen() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    FORWARDED.computeIfAbsent(JsonPath.read(body, "$.device.uniqueId"), imei -> new CopyOnWriteArrayList<>()).add(body);
                    exchange.sendResponseHeaders(FORWARDED.get(JsonPath.<String>read(body, "$.device.uniqueId")).size() == 1 ? 500 : 204, -1);
                }
            });
            server.start();
            Testcontainers.exposeHostPorts(server.getAddress().getPort());
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> forwarded(Tracked tracked) {
        return FORWARDED.getOrDefault(tracked.imei(), List.of());
    }

    private static Instant serverTime(String forwarded) {
        return OffsetDateTime.parse(JsonPath.read(forwarded, "$.position.serverTime")).toInstant();
    }

    private Object sendWithoutFix(Tracked tracked) {
        return RestClient.create("http://localhost:" + REAL.getMappedPort(5055)).get().uri("/?id={id}&batt=50", tracked.imei())
                .exchange((request, response) -> response.getStatusCode());
    }

    /** The way a tracker does it, with the simplest protocol that Traccar understands. */
    private Object send(Tracked tracked, Instant at) {
        return RestClient.create("http://localhost:" + REAL.getMappedPort(5055)).get()
                .uri("/?id={id}&timestamp={at}&lat=-25.9&lon=32.6&speed=20&accuracy=8", tracked.imei(), at.getEpochSecond())
                .exchange((request, response) -> response.getStatusCode());
    }

    private List<Instant> inTraccar(Tracked tracked, String time) {
        var traccar = RestClient.builder().baseUrl("http://localhost:" + REAL.getMappedPort(8082) + "/api")
                .defaultHeaders(headers -> headers.setBearerAuth("utp-traccar-service-token")).build();
        var device = JsonPath.<List<Integer>>read(traccar.get().uri("/devices?all=true").retrieve().body(String.class),
                "$[?(@.uniqueId == '" + tracked.imei() + "')].id").getFirst();
        return JsonPath.<List<String>>read(traccar.get().uri("/positions?deviceId={id}&from={from}&to={to}", device,
                Instant.now().minus(Duration.ofDays(20)), Instant.now().plus(Duration.ofDays(20))).retrieve().body(String.class), "$[*]." + time)
                .stream().map(text -> OffsetDateTime.parse(text).toInstant()).toList();
    }

    private List<String> recorded(Session session, Tracked tracked, Instant at) {
        return read(history(session, tracked.entityId(), at.minusSeconds(60), at.plusSeconds(60), "OPERATIONS"), "$[*].recordedAt");
    }
}
