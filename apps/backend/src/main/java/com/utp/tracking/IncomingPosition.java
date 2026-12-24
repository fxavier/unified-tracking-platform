package com.utp.tracking;

import java.time.Instant;

/**
 * A position as a provider reported it, already in UTP's units.
 *
 * @param eventId tells apart two positions of the same source at the same moment; the same position must always
 *     get the same value, however it reaches UTP
 * @param recordedAt when the source was there. One without a satellite fix may repeat an old place and time, and the
 *     provider does not always say so
 * @param reportedAt when the provider received it, which shows that the source was reporting then
 * @param hasFix false when the provider says that the source had no satellite fix
 */
public record IncomingPosition(String provider, String externalId, String eventId, Instant recordedAt,
        Instant reportedAt, boolean hasFix,
        double latitude, double longitude, Float accuracyMeters, Float speedKmh, Float heading, Float altitudeMeters,
        Integer batteryPercentage, Boolean ignition, Long odometerMeters) {
}
