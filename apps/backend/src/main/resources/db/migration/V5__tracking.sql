-- No foreign key to tracked_entity: erasure deletes positions explicitly and in batches.
CREATE TABLE position (
    organization_id    UUID        NOT NULL,
    entity_id          UUID        NOT NULL,
    source_id          UUID        NOT NULL,
    event_id           VARCHAR(64) NOT NULL,
    recorded_at        TIMESTAMPTZ NOT NULL,
    received_at        TIMESTAMPTZ NOT NULL,
    location           GEOGRAPHY(Point, 4326) NOT NULL,
    accuracy_meters    REAL     CHECK (accuracy_meters >= 0),
    speed_kmh          REAL     CHECK (speed_kmh >= 0),
    heading            REAL     CHECK (heading >= 0 AND heading < 360),
    altitude_meters    REAL,
    battery_percentage SMALLINT CHECK (battery_percentage BETWEEN 0 AND 100),
    ignition           BOOLEAN,
    odometer_meters    BIGINT   CHECK (odometer_meters >= 0),
    PRIMARY KEY (source_id, recorded_at, event_id)
);
CREATE INDEX idx_position_entity_time ON position (entity_id, recorded_at DESC);

CREATE TABLE latest_position (
    entity_id          UUID PRIMARY KEY,
    organization_id    UUID NOT NULL,
    source_id          UUID NOT NULL,
    recorded_at        TIMESTAMPTZ NOT NULL,
    received_at        TIMESTAMPTZ NOT NULL,
    location           GEOGRAPHY(Point, 4326) NOT NULL,
    accuracy_meters    REAL,
    speed_kmh          REAL,
    heading            REAL,
    battery_percentage SMALLINT,
    ignition           BOOLEAN,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE position_quarantine (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    source_id       UUID NOT NULL,
    event_id        VARCHAR(64) NOT NULL,
    recorded_at     TIMESTAMPTZ NOT NULL,
    reason          VARCHAR(40) NOT NULL,
    payload         JSONB NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL,
    UNIQUE (source_id, recorded_at, event_id, reason)
);

SELECT isolate_tenant('position'), isolate_tenant('latest_position'), isolate_tenant('position_quarantine');
