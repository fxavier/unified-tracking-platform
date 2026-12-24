package com.utp.tracking;

import java.time.Instant;
import java.util.UUID;

/** Where a tracked entity was at a moment. */
public record Position(UUID entityId, Instant recordedAt, double latitude, double longitude, Float accuracyMeters,
        Float speedKmh, Float heading, Integer batteryPercentage, Boolean ignition, Long odometerMeters) {
}
