-- Kept in the database rather than in a bucket: the files are small and live for a day at most, row-level security
-- covers them, and an erasure removes them in the same transaction as the positions.
CREATE TABLE export_file (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    entity_id       UUID NOT NULL,
    period          TSTZRANGE NOT NULL,
    name            VARCHAR(80) NOT NULL,
    content         BYTEA NOT NULL,
    link_hash       BYTEA NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_export_file_entity ON export_file (entity_id);
SELECT isolate_tenant('export_file');
