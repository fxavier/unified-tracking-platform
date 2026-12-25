-- What was removed or withdrawn, to do it again after the database was restored to an earlier moment (ADR-0022). Each row
-- is also a file outside the database. Identifiers and periods only: no coordinates, names or email addresses.
CREATE TABLE removal (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    kind            VARCHAR(20) NOT NULL,
    subject         UUID NOT NULL,
    -- How the subject was afterwards. Null when it was gone.
    state           JSONB,
    recorded_at     TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_removal_time ON removal (organization_id, recorded_at);
SELECT isolate_tenant('removal');
