package com.utp.tracking;

import java.time.Instant;

/**
 * A position as a provider reported it, already in UTP's units.
 *
 * @param eventId tells apart two positions of the same source at the same moment; the same position must always
 *     get the same value, however it reaches UTP
 * @param hasFix false when the source had no satellite fix and repeated an old location
 */
public record IncomingPosition(String provider, String externalId, String eventId, Instant recordedAt, boolean hasFix,
        double latitude, double longitude, Float accuracyMeters, Float speedKmh, Float heading, Float altitudeMeters,
        Integer batteryPercentage, Boolean ignition, Long odometerMeters) {
}
