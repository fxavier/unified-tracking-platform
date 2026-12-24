CREATE TABLE tracked_entity (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    type            VARCHAR(20) NOT NULL CHECK (type IN ('VEHICLE', 'ASSET')),
    name            VARCHAR(120) NOT NULL,
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    speed_limit_kmh REAL CHECK (speed_limit_kmh > 0),
    created_at      TIMESTAMPTZ NOT NULL,
    UNIQUE (organization_id, id)
);

CREATE TABLE vehicle_details (
    entity_id       UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    plate           VARCHAR(20) NOT NULL,
    make            VARCHAR(60),
    model           VARCHAR(60),
    UNIQUE (organization_id, plate),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE tracking_source (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    external_id     VARCHAR(64) NOT NULL,
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REVOKED')),
    model           VARCHAR(80),
    created_at      TIMESTAMPTZ NOT NULL,
    UNIQUE (organization_id, id)
);

-- Read before the organization is known, so it has no row-level security. Identifiers only (ADR-012).
CREATE TABLE source_directory (
    provider        VARCHAR(20) NOT NULL,
    external_id     VARCHAR(64) NOT NULL,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    PRIMARY KEY (provider, external_id),
    FOREIGN KEY (organization_id, source_id) REFERENCES tracking_source (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE source_assignment (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    entity_id       UUID NOT NULL,
    valid_during    TSTZRANGE NOT NULL CHECK (NOT isempty(valid_during)),
    FOREIGN KEY (organization_id, source_id) REFERENCES tracking_source (organization_id, id),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT source_assignment_one_entity EXCLUDE USING gist (source_id WITH =, valid_during WITH &&),
    CONSTRAINT source_assignment_one_source EXCLUDE USING gist (entity_id WITH =, valid_during WITH &&)
);

SELECT isolate_tenant('tracked_entity'), isolate_tenant('vehicle_details'), isolate_tenant('tracking_source'),
       isolate_tenant('source_assignment');
