package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;

@ExtendWith(OutputCaptureExtension.class)
class TrackingTests extends HttpTest {

    // Captured from Traccar 6.16 on 2026-12-24, with made-up coordinates.
    @Test
    void understandsWhatTraccarSends() throws IOException {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var message = new ClassPathResource("traccar-forward.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("351234567890123", truck.imei())
                .replaceFirst("\"fixTime\": \"[^\"]+\"", "\"fixTime\": \"" + now.toString().replace("Z", ".000+00:00") + "\"");

        http.post().uri("/internal/ingest/traccar").header("X-Traccar-Secret", TRACCAR_SECRET)
                .contentType(MediaType.APPLICATION_JSON).body(message).exchange().expectStatus().isNoContent();

        get(ana, "/tracking/latest").expectBody()
                .jsonPath("$.positions[0].entityId").isEqualTo(truck.entityId())
                .jsonPath("$.positions[0].recordedAt").isEqualTo(now.toString())
                .jsonPath("$.positions[0].latitude").isEqualTo(-25.96)
                .jsonPath("$.positions[0].longitude").isEqualTo(32.58)
                .jsonPath("$.positions[0].speedKmh").isEqualTo(37.04)
                .jsonPath("$.positions[0].heading").isEqualTo(0.0)
                .jsonPath("$.positions[0].batteryPercentage").isEqualTo(77)
                .jsonPath("$.positions[0].ignition").isEqualTo(true);
    }

    /** After a while without coverage a tracker delivers many at once, and they wait for each other. */
    @Test
    void membersCanLookWhileManyPositionsOfOneTrackerWait() throws Exception {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        try (var senders = Executors.newVirtualThreadPerTaskExecutor(); var other = POSTGRES.createConnection("")) {
            var holding = other.prepareStatement("SELECT pg_advisory_lock(hashtextextended('source ' || ?, 0))");
            holding.setString(1, truck.imei());
            holding.execute();
            var sent = IntStream.range(0, 30).mapToObj(i -> senders.submit(() -> report(truck, now.minusSeconds(i), -25.91, 32.61))).toList();
            Thread.sleep(500);

            get(ana, "/tracking/latest").expectStatus().isOk();

            other.createStatement().execute("SELECT pg_advisory_unlock_all()");
            for (var one : sent) {
                one.get();
            }
        }
        assertThat(HttpTest.<List<?>>read(history(ana, truck.entityId(), now.minusSeconds(60), now.plusSeconds(1), "OPERATIONS"), "$")).hasSize(30);
    }

    /** Traccar repeats what is refused, but takes no answer after 5 seconds. */
    @Test
    void aPositionThatWaitsTooLongIsRefusedSoThatTraccarSendsItAgain() throws Exception {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        try (var senders = Executors.newVirtualThreadPerTaskExecutor(); var other = POSTGRES.createConnection("")) {
            var holding = other.prepareStatement("SELECT pg_advisory_lock(hashtextextended('source ' || ?, 0))");
            holding.setString(1, truck.imei());
            holding.execute();
            var answers = new ExecutorCompletionService<Integer>(senders);
            // One more than there are places.
            IntStream.range(0, 6).forEach(i -> answers.submit(() -> report(truck.imei(), now.minusSeconds(i), -25.91, 32.61, Map.of())
                    .returnResult(Void.class).getStatus().value()));
            var first = answers.poll(4500, TimeUnit.MILLISECONDS);
            assertThat(first).as("an answer before Traccar gives up").isNotNull();
            assertThat(first.get()).isEqualTo(503);
            other.createStatement().execute("SELECT pg_advisory_unlock_all()");
            for (int i = 0; i < 5; i++) {
                assertThat(answers.take().get()).isEqualTo(204);
            }
        }
    }

    @Test
    void aLatePositionDoesNotMoveTheEntityOnTheMap() {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var now = Instant.now();
        report(truck, now, -25.90, 32.60);
        report(truck, now.minusSeconds(600), -25.80, 32.50);

        get(ana, "/tracking/latest").expectBody().jsonPath("$.positions[0].latitude").isEqualTo(-25.90);
    }

    @Test
    void telemetryThatIsNoLongerReportedDisappears() {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        report(truck, Instant.now().minusSeconds(60), -25.90, 32.60);
        report(truck.imei(), Instant.now(), -25.90, 32.60, Map.of("attributes", Map.of()));

        get(ana, "/tracking/latest").expectBody().jsonPath("$.positions[0].batteryPercentage").isEmpty()
                .jsonPath("$.positions[0].ignition").isEmpty();
    }

    @Test
    void doubtfulPositionsAreQuarantinedWithAReason() {
        var ana = newOrganization();
        var truck = trackedVehicle(ana);
        var now = Instant.now();
        report(truck.imei(), now, 91, 32.6, Map.of());
        report(truck.imei(), now.plus(Duration.ofMinutes(6)), -25.9, 32.6, Map.of());
        report(truck.imei(), now.minus(Duration.ofDays(31)), -25.9, 32.6, Map.of());
        report(truck.imei(), now, -25.9, 32.6, Map.of("valid", false));
        report(truck.imei(), now, -25.9, 32.6, Map.of("speed", -1));
        var spare = imei();
        post(ana, "/sources", Map.of("externalId", spare)).expectStatus().isCreated();
        report(spare, now, -25.9, 32.6, Map.of()).expectStatus().isNoContent();
        report(spare, now, -25.9, 32.6, Map.of()).expectStatus().isNoContent();

        assertThat(HttpTest.<List<?>>read(get(ana, "/tracking/latest"), "$.positions")).isEmpty();
        var quarantine = get(ana, "/tracking/quarantine");
        String body = new String(quarantine.expectBody().returnResult().getResponseBody());
        assertThat(com.jayway.jsonpath.JsonPath.<List<String>>read(body, "$[*].reason")).containsExactlyInAnyOrder(
                "INVALID_COORDINATES", "IN_THE_FUTURE", "TOO_OLD", "NO_FIX", "INVALID_TELEMETRY", "NO_ASSIGNMENT");
        assertThat(com.jayway.jsonpath.JsonPath.<List<Integer>>read(body, "$[*].count")).containsOnly(1);
        // Without the times, whose seconds can look like a coordinate.
        assertThat(body.replaceAll("T[\\d:.]+Z", "")).doesNotContain("25.9").doesNotContain("32.6");
    }

    @Test
    void membersSeeOnlyTheirOwnEntitiesOnTheMap() {
        var ana = newOrganization();
        var mine = trackedVehicle(ana);
        var hidden = trackedVehicle(ana);
        report(mine, Instant.now(), -25.9, 32.6);
        report(hidden, Instant.now(), -25.9, 32.6);
        var viewer = member(ana, "VIEWER", false);
        send(ana, org.springframework.http.HttpMethod.PUT, "/members/" + viewer.userId() + "/entity-access",
                List.of(Map.of("entityId", mine.entityId()))).expectStatus().isNoContent();

        assertThat(HttpTest.<List<String>>read(get(viewer, "/tracking/latest"), "$.positions[*].entityId"))
                .containsExactly(mine.entityId());
        assertThat(HttpTest.<List<?>>read(get(newOrganization(), "/tracking/latest"), "$.positions")).isEmpty();
    }

    @Test
    void refusesStrangersAndIgnoresUnknownTrackers() {
        var body = Map.of("position", Map.of(), "device", Map.of("id", 1, "uniqueId", imei()));
        http.post().uri("/internal/ingest/traccar").contentType(MediaType.APPLICATION_JSON).body(body).exchange()
                .expectStatus().isUnauthorized();
        http.post().uri("/internal/ingest/traccar").header("X-Traccar-Secret", "wrong")
                .contentType(MediaType.APPLICATION_JSON).body(body).exchange().expectStatus().isUnauthorized();

        report(imei(), Instant.now(), -25.9, 32.6, Map.of()).expectStatus().isNoContent();
    }

    @Test
    void coordinatesNeverReachTheLog(CapturedOutput output) {
        var truck = trackedVehicle(newOrganization());
        report(truck, Instant.now(), -25.9612345, 32.5812345);
        report(truck.imei(), Instant.now(), -95.9612345, 32.5812345, Map.of());
        report(imei(), Instant.now(), -25.9612345, 32.5812345, Map.of());
        http.post().uri("/internal/ingest/traccar").header("X-Traccar-Secret", TRACCAR_SECRET)
                .contentType(MediaType.APPLICATION_JSON).body("{\"position\":{\"latitude\":\"x-25.9612345\"}}").exchange()
                .expectStatus().isBadRequest();

        assertThat(output.getAll()).doesNotContain("5.9612345").doesNotContain("32.5812345");
    }
}
