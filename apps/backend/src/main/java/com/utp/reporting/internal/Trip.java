package com.utp.reporting.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.utp.tracking.Position;

/**
 * @param inProgress whether the entity may still be on its way at the end of what was asked for
 * @param estimated whether the distance was added up from positions instead of read from the odometer
 */
record Trip(Instant startedAt, Instant endedAt, boolean inProgress, double startLatitude, double startLongitude,
        double endLatitude, double endLongitude, long distanceMeters, boolean estimated) {

    /**
     * @param positions of one entity, oldest first
     * @param until the end of the period, or now when that is earlier
     */
    static List<Trip> in(List<Position> positions, Instant until, TripRules rules) {
        var trips = new ArrayList<Trip>();
        // Indexes of the positions at which each of these began; -1 when it is not the case.
        int trip = -1;
        int moving = -1;
        int still = -1;
        for (int i = 0; i < positions.size(); i++) {
            var position = positions.get(i);
            // A parked tracker often goes silent, so the pause itself has to be judged by how far the entity got.
            if (i > 0 && between(positions.get(i - 1), position).compareTo(rules.stop()) >= 0) {
                if (averageSpeed(positions.get(i - 1), position) <= rules.speedKmh()) {
                    if (trip >= 0) {
                        trips.add(of(positions.subList(trip, (still >= 0 ? still : i - 1) + 1), false));
                    }
                    trip = -1;
                    moving = -1;
                }
                still = -1;
            }
            var speed = position.speedKmh() != null ? position.speedKmh()
                    : i > 0 ? averageSpeed(positions.get(i - 1), position) : 0;
            if (speed > rules.speedKmh()) {
                still = -1;
                moving = moving < 0 ? i : moving;
                if (trip < 0 && between(positions.get(moving), position).compareTo(rules.start()) >= 0) {
                    trip = moving;
                }
            } else {
                moving = -1;
                still = still < 0 ? i : still;
                if (trip >= 0 && between(positions.get(still), position).compareTo(rules.stop()) >= 0) {
                    trips.add(of(positions.subList(trip, still + 1), false));
                    trip = -1;
                }
            }
        }
        if (trip >= 0) {
            var last = still >= 0 ? still : positions.size() - 1;
            var silence = Duration.between(positions.get(last).recordedAt(), until);
            trips.add(of(positions.subList(trip, last + 1), silence.compareTo(rules.stop()) < 0));
        }
        return trips;
    }

    private static Trip of(List<Position> positions, boolean inProgress) {
        var first = positions.getFirst();
        var last = positions.getLast();
        double sum = 0;
        boolean odometer = first.odometerMeters() != null;
        for (int i = 1; i < positions.size(); i++) {
            var from = positions.get(i - 1);
            var to = positions.get(i);
            sum += meters(from, to);
            // An odometer that is missing or goes backwards somewhere cannot be trusted for the whole trip.
            odometer = odometer && to.odometerMeters() != null && to.odometerMeters() >= from.odometerMeters();
        }
        return new Trip(first.recordedAt(), last.recordedAt(), inProgress, first.latitude(), first.longitude(),
                last.latitude(), last.longitude(),
                odometer ? last.odometerMeters() - first.odometerMeters() : Math.round(sum), !odometer);
    }

    private static Duration between(Position from, Position to) {
        return Duration.between(from.recordedAt(), to.recordedAt());
    }

    private static double averageSpeed(Position from, Position to) {
        var hours = between(from, to).toMillis() / 3_600_000.0;
        return hours == 0 ? 0 : meters(from, to) / 1000 / hours;
    }

    /** The haversine distance: within 0.5% of the exact one. */
    private static double meters(Position from, Position to) {
        var latitude = Math.sin(Math.toRadians(to.latitude() - from.latitude()) / 2);
        var longitude = Math.sin(Math.toRadians(to.longitude() - from.longitude()) / 2);
        var a = latitude * latitude + Math.cos(Math.toRadians(from.latitude())) * Math.cos(Math.toRadians(to.latitude()))
                * longitude * longitude;
        return 2 * 6_371_008.8 * Math.asin(Math.min(1, Math.sqrt(a)));
    }
}
