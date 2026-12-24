package com.utp.tracking;

import java.util.List;
import java.util.UUID;

/**
 * Reacts to new positions inside the ingestion transaction. Implemented by modules that {@code tracking} must not
 * depend on.
 */
public interface PositionBatchProcessor {

    /**
     * @param positions stored for the first time and more recent than any before, oldest first; late positions are
     *     never passed on
     */
    void process(UUID entityId, List<Position> positions);
}
