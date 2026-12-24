package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class GeofenceTests extends HttpTest {

    private static final double INSIDE = -25.900;
    private static final double OUTSIDE = -25.950;

    private final Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);

    @Test
    void aCrossingNeedsTwoPositionsInARowOnTheOtherSide() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        geofence(admin, "Depósito", truck);

        at(truck, 0, INSIDE);
        assertThat(crossings(admin)).as("the first evaluation is silent").isEmpty();
        at(truck, 1, OUTSIDE);
        at(truck, 2, INSIDE);
        at(truck, 3, OUTSIDE);
        assertThat(crossings(admin)).isEmpty();
        at(truck, 4, OUTSIDE);
        assertThat(crossings(admin)).containsExactly("EXITED " + minute(3));
        at(truck, 5, OUTSIDE);
        at(truck, 6, INSIDE);
        at(truck, 7, INSIDE);
        assertThat(crossings(admin)).containsExactly("ENTERED " + minute(6), "EXITED " + minute(3));
    }

    @Test
    void inaccurateAndLatePositionsAreIgnored() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        geofence(admin, "Depósito", truck);
        at(truck, 0, INSIDE);
        at(truck, 10, INSIDE);

        report(truck.imei(), minute(11), OUTSIDE, 32.6, Map.of("accuracy", 101.0));
        report(truck.imei(), minute(12), OUTSIDE, 32.6, Map.of("accuracy", 101.0));
        at(truck, 4, OUTSIDE);
        at(truck, 5, OUTSIDE);
        assertThat(crossings(admin)).isEmpty();
        // Nor did they count towards the two that are needed.
        report(truck.imei(), minute(13), OUTSIDE, 32.6, Map.of("accuracy", 100.0));
        assertThat(crossings(admin)).isEmpty();
        at(truck, 14, OUTSIDE);
        assertThat(crossings(admin)).containsExactly("EXITED " + minute(13));
    }

    @Test
    void theSamePositionsSentTwiceRecordACrossingOnce() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        geofence(admin, "Depósito", truck);
        for (int twice = 0; twice < 2; twice++) {
            at(truck, 0, INSIDE);
            at(truck, 1, OUTSIDE);
            at(truck, 1, OUTSIDE);
            at(truck, 2, OUTSIDE);
        }
        assertThat(crossings(admin)).containsExactly("EXITED " + minute(1));
    }

    @Test
    void aPolygonWorksLikeACircle() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var body = geofenceBody("Cidade", truck);
        body.remove("circle");
        body.put("polygon", List.of(point(-25.89, 32.59), point(-25.89, 32.61), point(-25.91, 32.61), point(-25.91, 32.59)));
        post(admin, "/geofences", body).expectStatus().isCreated();
        assertThat(HttpTest.<List<Double>>read(get(admin, "/geofences"), "$[0].polygon[*].latitude"))
                .containsExactly(-25.89, -25.89, -25.91, -25.91);

        at(truck, 0, OUTSIDE);
        at(truck, 1, INSIDE);
        at(truck, 2, INSIDE);
        assertThat(crossings(admin)).containsExactly("ENTERED " + minute(1));
    }

    @Test
    void changingTheShapeOrPausingStartsAgainSilently() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var id = geofence(admin, "Depósito", truck);
        at(truck, 0, INSIDE);

        // A new name changes nothing about where the truck is.
        var body = geofenceBody("Armazém", truck);
        put(admin, id, body);
        at(truck, 1, OUTSIDE);
        at(truck, 2, OUTSIDE);
        assertThat(crossings(admin)).containsExactly("EXITED " + minute(1));

        body.put("circle", Map.of("center", point(OUTSIDE, 32.6), "radiusMeters", 500));
        put(admin, id, body);
        at(truck, 3, OUTSIDE);
        at(truck, 4, OUTSIDE);
        body.put("active", false);
        put(admin, id, body);
        at(truck, 5, INSIDE);
        at(truck, 6, INSIDE);
        body.put("active", true);
        put(admin, id, body);
        at(truck, 7, INSIDE);
        at(truck, 8, INSIDE);
        assertThat(crossings(admin)).hasSize(1);

        send(admin, HttpMethod.DELETE, "/geofences/" + id, null).expectStatus().isNoContent();
        assertThat(crossings(admin)).isEmpty();
        send(admin, HttpMethod.DELETE, "/geofences/" + id, null).expectStatus().isNotFound();
    }

    @Test
    void savingAShapeAsItWasShownDoesNotForgetWhoIsInside() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        // As precise as a click on the map.
        var polygon = geofenceBody("Cidade", truck);
        polygon.remove("circle");
        polygon.put("polygon", List.of(point(-25.89012345678912, 32.59012345678912), point(-25.89012345678912, 32.61012345678912),
                point(-25.91012345678912, 32.61012345678912), point(-25.91012345678912, 32.59012345678912)));
        var circle = geofenceBody("Depósito", truck);
        circle.put("circle", Map.of("center", point(-25.90012345678912, 32.60012345678912), "radiusMeters", 1000));
        for (var body : List.of(polygon, circle)) {
            post(admin, "/geofences", body).expectStatus().isCreated();
        }
        at(truck, 0, INSIDE);

        for (var shown : HttpTest.<List<Map<String, Object>>>read(get(admin, "/geofences"), "$")) {
            shown.put("alertOnExit", true);
            put(admin, (String) shown.remove("id"), shown);
        }
        at(truck, 1, OUTSIDE);
        at(truck, 2, OUTSIDE);
        assertThat(crossings(admin)).containsExactly("EXITED " + minute(1), "EXITED " + minute(1));
    }

    @Test
    void anImpossibleShapeIsRejected() {
        var admin = newOrganization();
        var both = geofenceBody("X", null);
        both.put("polygon", List.of(point(0, 0), point(0, 1), point(1, 1)));
        var neither = geofenceBody("X", null);
        neither.remove("circle");
        var bowTie = geofenceBody("X", null);
        bowTie.remove("circle");
        bowTie.put("polygon", List.of(point(0, 0), point(1, 1), point(0, 1), point(1, 0)));
        var tooSmall = geofenceBody("X", null);
        tooSmall.put("circle", Map.of("center", point(0, 0), "radiusMeters", 49));
        for (var body : List.of(both, neither, bowTie, tooSmall)) {
            post(admin, "/geofences", body).expectStatus().isBadRequest();
        }
    }

    @Test
    void membersSeeOnlyCrossingsOfEntitiesTheyCanAccess() {
        var admin = newOrganization();
        var visible = trackedVehicle(admin);
        var hidden = trackedVehicle(admin);
        var body = geofenceBody("Depósito", visible);
        body.put("entityIds", List.of(visible.entityId(), hidden.entityId()));
        String id = read(post(admin, "/geofences", body).expectStatus().isCreated(), "$.id");
        for (var truck : List.of(visible, hidden)) {
            at(truck, 0, INSIDE);
            at(truck, 1, OUTSIDE);
            at(truck, 2, OUTSIDE);
        }
        var manager = member(admin, "MANAGER", false);
        send(admin, HttpMethod.PUT, "/members/" + manager.userId() + "/entity-access",
                List.of(Map.of("entityId", visible.entityId()))).expectStatus().is2xxSuccessful();

        assertThat(HttpTest.<List<String>>read(get(manager, "/crossings"), "$.items[*].entityId")).containsExactly(visible.entityId());
        assertThat(HttpTest.<List<String>>read(get(manager, "/geofences"), "$[0].entityIds")).containsExactly(visible.entityId());

        // A limited manager can neither link what they cannot see nor unlink it by accident.
        post(manager, "/geofences", geofenceBody("Outra", hidden)).expectStatus().isNotFound();
        // Nor change or delete it, because that would also affect what they cannot see.
        var changed = geofenceBody("Depósito", visible);
        changed.put("active", false);
        send(manager, HttpMethod.PUT, "/geofences/" + id, changed).expectStatus().isForbidden();
        send(manager, HttpMethod.DELETE, "/geofences/" + id, null).expectStatus().isForbidden();
        assertThat(HttpTest.<Boolean>read(get(admin, "/geofences"), "$[0].active")).isTrue();
        put(manager, id, geofenceBody("Depósito", null));
        String own = read(post(manager, "/geofences", geofenceBody("Minha", visible)).expectStatus().isCreated(), "$.id");
        put(manager, own, geofenceBody("Minha 2", visible));
        send(manager, HttpMethod.DELETE, "/geofences/" + own, null).expectStatus().isNoContent();
        assertThat(HttpTest.<List<String>>read(get(admin, "/geofences"), "$[0].entityIds")).containsExactly(hidden.entityId());

        post(member(admin, "OPERATOR", true), "/geofences", geofenceBody("X", null)).expectStatus().isForbidden();
        get(member(admin, "VIEWER", true), "/crossings").expectStatus().isForbidden();
        send(newOrganization(), HttpMethod.DELETE, "/geofences/" + id, null).expectStatus().isNotFound();
    }

    private void put(Session session, String id, Object body) {
        send(session, HttpMethod.PUT, "/geofences/" + id, body).expectStatus().isNoContent();
    }

    private Instant minute(int minute) {
        return start.plusSeconds(60L * minute);
    }

    private void at(Tracked truck, int minute, double latitude) {
        report(truck, minute(minute), latitude, 32.6);
    }
}
