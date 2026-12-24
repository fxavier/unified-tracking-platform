-- No foreign key to the entity: this must keep stopping erased positions after the entity is deleted.
CREATE TABLE erasure (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    entity_id       UUID NOT NULL,
    period          TSTZRANGE NOT NULL CHECK (NOT isempty(period)),
    requested_by    UUID NOT NULL,
    requested_at    TIMESTAMPTZ NOT NULL,
    -- When the provider's copy was gone as well.
    completed_at    TIMESTAMPTZ,
    UNIQUE (organization_id, id)
);
CREATE INDEX idx_erasure_entity ON erasure (entity_id);

-- Which trackers were on the entity during the erased period, and when.
CREATE TABLE erased_source_period (
    organization_id    UUID NOT NULL,
    erasure_id         UUID NOT NULL,
    external_id        VARCHAR(64) NOT NULL,
    period             TSTZRANGE NOT NULL,
    provider_erased_at TIMESTAMPTZ,
    PRIMARY KEY (erasure_id, external_id, period),
    FOREIGN KEY (organization_id, erasure_id) REFERENCES erasure (organization_id, id)
);
CREATE INDEX idx_erased_source_period_source ON erased_source_period (external_id);

SELECT isolate_tenant('erasure'), isolate_tenant('erased_source_period');

-- When the position behind the present state was recorded, so that erasing that moment can forget the state too.
ALTER TABLE geofence_entity ADD COLUMN evaluated_at TIMESTAMPTZ;
