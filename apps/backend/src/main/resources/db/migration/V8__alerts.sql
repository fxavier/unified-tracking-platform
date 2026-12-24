ALTER TABLE geofence
    ADD COLUMN alert_on_entry BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN alert_on_exit  BOOLEAN NOT NULL DEFAULT false,
    -- Days as ISO numbers, 1 is Monday. No active hours at all means always.
    ADD COLUMN active_days    SMALLINT[] CHECK (active_days <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[] AND cardinality(active_days) > 0),
    ADD COLUMN active_from    TIME,
    ADD COLUMN active_to      TIME,
    ADD CHECK (num_nulls(active_days, active_from, active_to) IN (0, 3));

ALTER TABLE crossing ADD UNIQUE (organization_id, id);

CREATE TABLE alert (
    id                   UUID PRIMARY KEY,
    organization_id      UUID NOT NULL,
    entity_id            UUID NOT NULL,
    type                 VARCHAR(20) NOT NULL
        CHECK (type IN ('GEOFENCE_ENTERED', 'GEOFENCE_EXITED', 'OFFLINE', 'OVERSPEED', 'LOW_BATTERY')),
    -- One alert per crossing, however often it is processed. Erasing the crossing erases its alert.
    crossing_id          UUID UNIQUE,
    geofence_id          UUID,
    occurred_at          TIMESTAMPTZ NOT NULL,
    ended_at             TIMESTAMPTZ CHECK (ended_at >= occurred_at),
    acknowledged_by      UUID,
    acknowledged_by_name VARCHAR(200),
    acknowledged_at      TIMESTAMPTZ,
    UNIQUE (organization_id, id),
    CHECK ((type IN ('GEOFENCE_ENTERED', 'GEOFENCE_EXITED')) = (crossing_id IS NOT NULL AND geofence_id IS NOT NULL)),
    CHECK (crossing_id IS NULL OR ended_at IS NULL),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, crossing_id) REFERENCES crossing (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_alert_time ON alert (organization_id, occurred_at DESC, id DESC);
CREATE INDEX idx_alert_entity ON alert (entity_id, occurred_at);
-- A condition has at most one alert that has not ended.
CREATE UNIQUE INDEX uq_alert_unresolved ON alert (entity_id, type) WHERE crossing_id IS NULL AND ended_at IS NULL;

SELECT isolate_tenant('alert');

-- Spring Modulith's event publication registry. Events hold identifiers only and are deleted once handled.
CREATE TABLE event_publication (
    id                     UUID PRIMARY KEY,
    listener_id            TEXT NOT NULL,
    event_type             TEXT NOT NULL,
    serialized_event       TEXT NOT NULL,
    publication_date       TIMESTAMPTZ NOT NULL,
    completion_date        TIMESTAMPTZ,
    status                 TEXT,
    completion_attempts    INT,
    last_resubmission_date TIMESTAMPTZ
);
CREATE INDEX event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx ON event_publication (completion_date);
