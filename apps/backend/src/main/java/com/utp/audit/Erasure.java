package com.utp.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything that shows where an entity was from {@code from} up to but not including {@code to} has to go.
 *
 * @param sources the trackers that were on the entity during that time, each with its part of it
 */
public record Erasure(UUID id, UUID entityId, Instant from, Instant to, List<SourcePeriod> sources) {

    /** Stands for "from the beginning". */
    public static final Instant BEGINNING = Instant.EPOCH;

    public record SourcePeriod(UUID sourceId, String externalId, Instant from, Instant to) {
    }

    public boolean covers(Instant moment) {
        return !moment.isBefore(from) && moment.isBefore(to);
    }
}
