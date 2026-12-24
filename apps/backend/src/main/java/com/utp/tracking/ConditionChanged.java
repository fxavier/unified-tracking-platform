package com.utp.tracking;

import java.time.Instant;
import java.util.UUID;

/**
 * Something that lasts has started or ended. Never published for each position (ADR-014).
 *
 * @param conditionId the same at the start and at the end, and different when the same thing happens again
 * @param endedAt null while it lasts
 */
public record ConditionChanged(UUID organizationId, UUID conditionId, UUID entityId, Type type, Instant startedAt,
        Instant endedAt) {

    public enum Type {
        OFFLINE, OVERSPEED, LOW_BATTERY
    }
}
