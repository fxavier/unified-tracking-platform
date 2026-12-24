package com.utp.fleet;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Implemented by modules that keep data about an entity which has to be erased before the entity can be deleted. */
public interface EntityInUse {

    record StoredPeriod(UUID sourceId, Instant from, Instant to) {
    }

    boolean hasData(UUID entityId);

    /** When each source reported what is stored about the entity. A period never includes data of another entity. */
    List<StoredPeriod> storedPeriods(UUID entityId, Instant from, Instant to);
}
