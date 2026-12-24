package com.utp.integrations.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Map;

import com.utp.tracking.IncomingPosition;

/** What Traccar forwards. Its names and units stay inside this module. */
record TraccarMessage(Position position, Device device) {

    private static final double KMH_PER_KNOT = 1.852;

    record Device(long id, String uniqueId) {
    }

    /**
     * @param id Traccar's own, 0 in what it forwards
     * @param serverTime when Traccar received it, the same however often it tries to forward it
     */
    record Position(long id, OffsetDateTime fixTime, OffsetDateTime serverTime, boolean valid, double latitude, double longitude, double altitude,
            double speed, double course, double accuracy, Map<String, Object> attributes) {

        IncomingPosition toIncoming(String uniqueId) {
            return new IncomingPosition("traccar", uniqueId, eventId(), fixTime.toInstant(),
                    // Without it, nothing is known about when the tracker reported except that it was after this.
                    (serverTime == null ? fixTime : serverTime).toInstant(), valid, latitude, longitude,
                    // Traccar sends 0 when the tracker does not report its accuracy.
                    accuracy == 0 ? null : (float) accuracy,
                    (float) (speed * KMH_PER_KNOT), (float) (course % 360), (float) altitude,
                    number("batteryLevel") == null ? null : (int) Math.round(number("batteryLevel")),
                    attributes.get("ignition") instanceof Boolean ignition ? ignition : null,
                    number("odometer") == null ? null : Math.round(number("odometer")));
        }

        private Double number(String attribute) {
            return attributes.get(attribute) instanceof Number number ? number.doubleValue() : null;
        }

        /**
         * Derived from the content, because Traccar forwards a position before storing it and so sends 0 as its
         * identifier. The same position read later through its API has a real one.
         */
        private String eventId() {
            var content = latitude + "|" + longitude + "|" + speed + "|" + course + "|" + attributes.get("ignition");
            try {
                var hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
                return "traccar:" + HexFormat.of().formatHex(hash, 0, 16);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
