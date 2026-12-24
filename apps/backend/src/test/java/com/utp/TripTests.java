package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class TripTests extends HttpTest {

    /** 1000 m of latitude. */
    private static final double KILOMETRE = 1 / 111.195;

    private final Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(6));
    private double latitude = -25.9;

    @Test
    void aTripStartsAfterTwoMinutesOfMovementAndEndsAfterFiveStandingStill() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        stand(truck, 0);
        drive(truck, 1, 10);
        stand(truck, 11, 13);
        drive(truck, 14, 20);
        stand(truck, 21, 25, 26);
        drive(truck, 40, 41);
        stand(truck, 42, 60);

        List<Map<String, Object>> trips = read(trips(admin, truck, "OPERATIONS").expectStatus().isOk(), "$");
        // The three-minute stop belongs to the trip, and the last movement was too short to be one.
        assertThat(trips).hasSize(1);
        assertThat(trips.getFirst()).containsEntry("startedAt", minute(1).toString())
                .containsEntry("endedAt", minute(21).toString()).containsEntry("inProgress", false)
                .containsEntry("estimated", true);
        assertThat(((Number) trips.getFirst().get("distanceMeters")).doubleValue()).isCloseTo(16_000, within(50.0));
    }

    @Test
    void aSilentParkedTrackerEndsTheTripButACoverageGapDoesNot() {
        var admin = newOrganization();
        var parked = trackedVehicle(admin);
        drive(parked, 0, 5);
        latitude -= KILOMETRE;
        report(parked, 60);
        drive(parked, 61, 65);
        assertThat(ends(admin, parked)).containsExactly(minute(5).toString(), minute(65).toString());

        var outOfCoverage = trackedVehicle(admin);
        drive(outOfCoverage, 0, 5);
        latitude -= 54 * KILOMETRE;
        drive(outOfCoverage, 60, 65);
        assertThat(ends(admin, outOfCoverage)).containsExactly(minute(65).toString());
    }

    @Test
    void aLatePositionChangesATripThatWasAlreadyShown() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        drive(truck, 0, 5);
        stand(truck, 6, 12);
        assertThat(ends(admin, truck)).containsExactly(minute(6).toString());

        latitude = -25.8;
        report(truck, 8);
        report(truck, 9);
        assertThat(ends(admin, truck)).containsExactly(minute(12).toString());
    }

    @Test
    void theDistanceComesFromTheOdometerWhenThereIsOne() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        for (int i = 0; i < 5; i++) {
            latitude -= KILOMETRE;
            report(truck.imei(), minute(i), latitude, 32.6, Map.of("attributes", Map.of("odometer", 500_000 + i * 1200)));
        }
        Map<String, Object> trip = read(trips(admin, truck, "OPERATIONS"), "$[0]");
        assertThat(trip).containsEntry("distanceMeters", 4800).containsEntry("estimated", false);
    }

    @Test
    void aTripThatMayStillBeGoingOnSaysSo() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        for (int i = 4; i >= 0; i--) {
            latitude -= KILOMETRE;
            report(truck, now.minusSeconds(60L * i), latitude, 32.6);
        }
        assertThat(HttpTest.<Boolean>read(trips(admin, truck, "OPERATIONS"), "$[0].inProgress")).isTrue();
        clock.advance(Duration.ofMinutes(10));
        assertThat(HttpTest.<Boolean>read(trips(admin, truck, "OPERATIONS"), "$[0].inProgress")).isFalse();
    }

    @Test
    void aReportCoversAtMost31DaysAndNeedsAPurpose() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var path = "/reports/trips?entityId=" + truck.entityId() + "&to=" + start + "&from=";
        get(admin, path + start.minus(Duration.ofDays(31)) + "&purpose=OPERATIONS").expectStatus().isOk();
        get(admin, path + start.minus(Duration.ofDays(31)).minusSeconds(1) + "&purpose=OPERATIONS").expectStatus().isBadRequest();
        get(admin, path + start.minusSeconds(60)).expectStatus().isBadRequest();
        for (var role : List.of("OPERATOR", "VIEWER")) {
            trips(member(admin, role, true), truck, "OPERATIONS").expectStatus().isForbidden();
        }
        trips(member(admin, "MANAGER", false), truck, "OPERATIONS").expectStatus().isNotFound();
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action=='TRIPS_VIEWED')].purpose"))
                .containsExactly("OPERATIONS");
    }

    @Test
    void anExportIsDownloadedThroughALinkThatLasts15Minutes() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        drive(truck, 0, 5);
        stand(truck, 6, 12);

        export(admin, truck, "TRIPS", null).expectStatus().isBadRequest();
        String trips = read(export(admin, truck, "TRIPS", "CUSTOMER_QUERY").expectStatus().isCreated(), "$.path");
        String history = read(export(admin, truck, "HISTORY", "PRIVACY_REQUEST").expectStatus().isCreated(), "$.path");

        assertThat(text(download(trips).expectStatus().isOk()).lines()).hasSize(2).last().asString().contains(";Não;5,").endsWith("32,6");
        assertThat(text(download(history).expectStatus().isOk()).lines()).hasSize(9);
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action=~/.*_EXPORTED/)].purpose"))
                .containsExactly("PRIVACY_REQUEST", "CUSTOMER_QUERY");
        // The same link under another organization, or a changed one, opens nothing.
        download(trips.replace(admin.organizationId().toString(), newOrganization().organizationId().toString())).expectStatus().isNotFound();
        download(trips + "x").expectStatus().isNotFound();

        clock.advance(Duration.ofMinutes(16));
        download(trips).expectStatus().isNotFound();
    }

    @Test
    void anExportIsDeletedAfter24Hours(@Autowired JdbcClient jdbc, @Autowired TransactionTemplate transaction) {
        var admin = newOrganization();
        export(admin, trackedVehicle(admin), "TRIPS", "OPERATIONS").expectStatus().isCreated();
        // Nothing in the API shows this, because the link stopped working long before.
        Runnable cleanUp = () -> runJob("ExportService.deleteOldFiles");
        cleanUp.run();
        assertThat(files(jdbc, transaction, admin)).isEqualTo(1);
        clock.advance(Duration.ofHours(25));
        cleanUp.run();
        assertThat(files(jdbc, transaction, admin)).isZero();
    }

    @Test
    void onlySomeRolesMayExport() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        for (var role : List.of("OPERATOR", "VIEWER")) {
            export(member(admin, role, true), truck, "TRIPS", "OPERATIONS").expectStatus().isForbidden();
        }
        export(member(admin, "MANAGER", false), truck, "TRIPS", "OPERATIONS").expectStatus().isNotFound();
        export(member(admin, "MANAGER", true), truck, "TRIPS", "OPERATIONS").expectStatus().isCreated();
    }

    private static int files(JdbcClient jdbc, TransactionTemplate transaction, Session admin) {
        return Tenant.callAs(admin.organizationId(), () -> transaction.execute(status ->
                jdbc.sql("SELECT count(*) FROM export_file").query(Integer.class).single()));
    }

    private Instant minute(int minute) {
        return start.plusSeconds(60L * minute);
    }

    /** One kilometre a minute, reported every minute. */
    private void drive(Tracked truck, int from, int to) {
        for (int i = from; i <= to; i++) {
            latitude -= KILOMETRE;
            report(truck, i);
        }
    }

    private void report(Tracked truck, int minute) {
        report(truck, minute(minute), latitude, 32.6);
    }

    private void stand(Tracked truck, int... minutes) {
        for (var i : minutes) {
            report(truck.imei(), minute(i), latitude, 32.6, Map.of("speed", 0.0)).expectStatus().isNoContent();
        }
    }

    private RestTestClient.ResponseSpec trips(Session session, Tracked truck, String purpose) {
        return get(session, "/reports/trips?entityId=" + truck.entityId() + "&from=" + start.minusSeconds(60) + "&to="
                + clock.instant().plusSeconds(60) + "&purpose=" + purpose);
    }

    private List<String> ends(Session session, Tracked truck) {
        return read(trips(session, truck, "OPERATIONS").expectStatus().isOk(), "$[*].endedAt");
    }

    private RestTestClient.ResponseSpec export(Session session, Tracked truck, String kind, String purpose) {
        var body = new java.util.HashMap<String, Object>(Map.of("entityId", truck.entityId(), "kind", kind,
                "from", start.minusSeconds(60).toString(), "to", start.plus(Duration.ofHours(5)).toString()));
        if (purpose != null) {
            body.put("purpose", purpose);
        }
        return post(session, "/exports", body);
    }

    private RestTestClient.ResponseSpec download(String path) {
        return http.get().uri(URI.create("/api/v1" + path)).exchange();
    }

    private static String text(RestTestClient.ResponseSpec response) {
        return new String(response.expectBody().returnResult().getResponseBody(), StandardCharsets.UTF_8);
    }
}
