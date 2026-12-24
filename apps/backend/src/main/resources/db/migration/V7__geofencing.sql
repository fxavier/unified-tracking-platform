CREATE TABLE geofence (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    name            VARCHAR(120) NOT NULL,
    center          GEOGRAPHY(Point, 4326),
    radius_meters   REAL CHECK (radius_meters BETWEEN 50 AND 100000),
    area            GEOGRAPHY(Polygon, 4326),
    active          BOOLEAN NOT NULL DEFAULT true,
    UNIQUE (organization_id, id),
    CHECK ((center IS NOT NULL AND radius_meters IS NOT NULL AND area IS NULL)
        OR (center IS NULL AND radius_meters IS NULL AND area IS NOT NULL))
);

-- Where each linked entity stands. inside is null until the first position after linking or changing the shape.
CREATE TABLE geofence_entity (
    organization_id UUID NOT NULL,
    geofence_id     UUID NOT NULL,
    entity_id       UUID NOT NULL,
    inside          BOOLEAN,
    -- When the entity was first seen on the other side, while one more position is needed to believe it.
    pending_since   TIMESTAMPTZ,
    PRIMARY KEY (geofence_id, entity_id),
    FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_geofence_entity_entity ON geofence_entity (entity_id);

CREATE TABLE crossing (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    geofence_id     UUID NOT NULL,
    entity_id       UUID NOT NULL,
    transition      VARCHAR(10) NOT NULL CHECK (transition IN ('ENTERED', 'EXITED')),
    occurred_at     TIMESTAMPTZ NOT NULL,
    UNIQUE (geofence_id, entity_id, occurred_at, transition),
    FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_crossing_time ON crossing (organization_id, occurred_at DESC, id DESC);
CREATE INDEX idx_crossing_entity ON crossing (entity_id, occurred_at);

SELECT isolate_tenant('geofence'), isolate_tenant('geofence_entity'), isolate_tenant('crossing');
