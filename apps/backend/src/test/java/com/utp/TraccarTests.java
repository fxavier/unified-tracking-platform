package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/** The only test that talks to a real Traccar: it proves that FakeTraccar behaves as Traccar does. */
@Testcontainers
class TraccarTests extends HttpTest {

    // Its configuration forwards to a host that does not exist here, so everything it receives needs recovering.
    @Container
    static final GenericContainer<?> REAL = new GenericContainer<>("traccar/traccar:6.16")
            .withCopyFileToContainer(MountableFile.forHostPath("../../infrastructure/docker/traccar/traccar.xml"),
                    "/opt/traccar/conf/traccar.xml")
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
        await().untilAsserted(() -> assertThat(inTraccar(truck)).containsExactly(daysAgo, now, fast, fast.plusSeconds(1)));
        post(admin, "/entities/" + truck.entityId() + "/erasure", java.util.Map.of()).expectStatus().isAccepted();
        runJob("TraccarErasure.erase");
        assertThat(inTraccar(truck)).isEmpty();
        assertThat(HttpTest.<Object>read(get(admin, "/erasures"), "$[0].completedAt")).isNotNull();
        runJob("TraccarSync.reconcile");
        assertThat(recorded(admin, truck, now)).isEmpty();
    }

    /** The way a tracker does it, with the simplest protocol that Traccar understands. */
    private Object send(Tracked tracked, Instant at) {
        return RestClient.create("http://localhost:" + REAL.getMappedPort(5055)).get()
                .uri("/?id={id}&timestamp={at}&lat=-25.9&lon=32.6&speed=20&accuracy=8", tracked.imei(), at.getEpochSecond())
                .exchange((request, response) -> response.getStatusCode());
    }

    private List<Instant> inTraccar(Tracked tracked) {
        var traccar = RestClient.builder().baseUrl("http://localhost:" + REAL.getMappedPort(8082) + "/api")
                .defaultHeaders(headers -> headers.setBearerAuth("utp-traccar-service-token")).build();
        var device = JsonPath.<List<Integer>>read(traccar.get().uri("/devices?all=true").retrieve().body(String.class),
                "$[?(@.uniqueId == '" + tracked.imei() + "')].id").getFirst();
        return JsonPath.<List<String>>read(traccar.get().uri("/positions?deviceId={id}&from={from}&to={to}", device,
                Instant.now().minus(Duration.ofDays(20)), Instant.now().plus(Duration.ofDays(20))).retrieve().body(String.class), "$[*].fixTime")
                .stream().map(time -> OffsetDateTime.parse(time).toInstant()).toList();
    }

    private List<String> recorded(Session session, Tracked tracked, Instant at) {
        return read(history(session, tracked.entityId(), at.minusSeconds(60), at.plusSeconds(60), "OPERATIONS"), "$[*].recordedAt");
    }
}
