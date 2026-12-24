-- Replaces both default silences (2 h with the ignition on, 24 h otherwise) for one entity.
ALTER TABLE tracked_entity ADD COLUMN offline_after_minutes INTEGER CHECK (offline_after_minutes BETWEEN 5 AND 43200);

-- When the entity last reported anything, late positions included. received_at belongs to the latest position itself.
ALTER TABLE latest_position ADD COLUMN last_received_at TIMESTAMPTZ;
UPDATE latest_position SET last_received_at = received_at;
ALTER TABLE latest_position ALTER COLUMN last_received_at SET NOT NULL;

-- What is going on with an entity. id and started_at are set while the condition lasts.
CREATE TABLE entity_condition (
    organization_id UUID NOT NULL,
    entity_id       UUID NOT NULL,
    type            VARCHAR(20) NOT NULL CHECK (type IN ('OFFLINE', 'OVERSPEED', 'LOW_BATTERY')),
    id              UUID,
    started_at      TIMESTAMPTZ,
    -- When a change was first seen, while one more position is needed to believe it.
    pending_since   TIMESTAMPTZ,
    PRIMARY KEY (entity_id, type),
    CHECK ((id IS NULL) = (started_at IS NULL)),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);
SELECT isolate_tenant('entity_condition');
