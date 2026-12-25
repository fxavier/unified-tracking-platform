package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;

class HistoryTests extends HttpTest {

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Test
    void showsWhereAnEntityWasAndRecordsWhoLookedAndWhy() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(60), -25.91, 32.61);
        report(truck, now.minusSeconds(120), -25.92, 32.62);
        var manager = member(admin, "MANAGER", true);

        assertThat(HttpTest.<List<Double>>read(history(manager, truck.entityId(), now.minusSeconds(3600), now, "INCIDENT")
                .expectStatus().isOk(), "$[*].latitude")).containsExactly(-25.92, -25.91);

        var log = new String(get(admin, "/audit-events").expectBody().returnResult().getResponseBody());
        Map<String, Object> entry = JsonPath.<List<Map<String, Object>>>read(log, "$.items[?(@.action == 'HISTORY_VIEWED')]").getFirst();
        assertThat(entry).containsEntry("actorId", manager.userId().toString()).containsEntry("entityId", truck.entityId())
                .containsEntry("purpose", "INCIDENT").containsEntry("from", now.minusSeconds(3600).toString())
                .containsEntry("to", now.toString());
        // Without the times, whose seconds can look like a coordinate.
        assertThat(log.replaceAll("T[\\d:.]+Z", "")).doesNotContain("25.9").doesNotContain("32.6");
    }

    /** A driver that refuses a type does so with an exception. One for each of a day's 8,640 positions took most of the time. */
    @Test
    void readingAHistoryDoesNotThrowForEachPosition() throws Exception {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        for (int i = 1; i <= 20; i++) {
            report(truck, now.minusSeconds(i), -25.91, 32.61);
        }
        try (var recording = new Recording()) {
            recording.enable("jdk.JavaExceptionThrow");
            recording.start();
            assertThat(HttpTest.<List<?>>read(history(admin, truck.entityId(), now.minusSeconds(3600), now, "OPERATIONS"), "$")).hasSize(20);
            assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/latest"), "$.positions")).hasSize(1);
            recording.stop();
            var file = Files.createTempFile("history", ".jfr");
            recording.dump(file);
            assertThat(RecordingFile.readAllEvents(file)).extracting(event -> event.getClass("thrownClass").getName())
                    .filteredOn("org.postgresql.util.PSQLException"::equals).hasSizeLessThan(20);
            Files.delete(file);
        }
    }

    @Test
    void aValidPurposeIsRequired() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        history(admin, truck.entityId(), now.minusSeconds(60), now, null).expectStatus().isBadRequest();
        history(admin, truck.entityId(), now.minusSeconds(60), now, "CURIOSITY").expectStatus().isBadRequest();
    }

    @Test
    void aRequestCoversAtMostSevenDays() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        history(admin, truck.entityId(), now.minus(Duration.ofDays(7)), now, "OPERATIONS").expectStatus().isOk();
        history(admin, truck.entityId(), now.minus(Duration.ofDays(7)).minusSeconds(1), now, "OPERATIONS").expectStatus().isBadRequest();
        history(admin, truck.entityId(), now, now, "OPERATIONS").expectStatus().isBadRequest();
    }

    @Test
    void aLatePositionBelongsToTheVehicleThatCarriedTheTrackerThen() {
        var admin = newOrganization();
        var before = vehicle(admin, "AAA-1");
        var after = vehicle(admin, "AAA-2");
        var imei = imei();
        String tracker = read(post(admin, "/sources", Map.of("externalId", imei)), "$.id");
        var moved = now.minus(Duration.ofHours(1));
        String first = read(assign(admin, tracker, before, now.minus(Duration.ofDays(2)).toString()), "$.id");
        post(admin, "/sources/" + tracker + "/assignments/" + first + "/end", Map.of("to", moved.toString())).expectStatus().isNoContent();
        assign(admin, tracker, after, moved.toString()).expectStatus().isCreated();

        report(imei, moved.minusSeconds(600), -25.91, 32.61, Map.of());

        assertThat(HttpTest.<List<?>>read(history(admin, before, now.minus(Duration.ofDays(1)), now, "OPERATIONS"), "$")).hasSize(1);
        assertThat(HttpTest.<List<?>>read(history(admin, after, now.minus(Duration.ofDays(1)), now, "OPERATIONS"), "$")).isEmpty();
    }

    @Test
    void theSamePositionSentTwiceIsStoredOnce() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now, -25.91, 32.61);
        report(truck, now, -25.91, 32.61);

        assertThat(HttpTest.<List<?>>read(history(admin, truck.entityId(), now, now.plusSeconds(1), "OPERATIONS"), "$")).hasSize(1);
    }

    @Test
    void onlySomeRolesMayLookAndOnlyAtWhatTheyCanSee() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        for (var role : List.of("OPERATOR", "VIEWER")) {
            history(member(admin, role, true), truck.entityId(), now.minusSeconds(60), now, "OPERATIONS").expectStatus().isForbidden();
        }
        history(member(admin, "MANAGER", false), truck.entityId(), now.minusSeconds(60), now, "OPERATIONS").expectStatus().isNotFound();
        history(newOrganization(), truck.entityId(), now.minusSeconds(60), now, "OPERATIONS").expectStatus().isNotFound();
    }
}
