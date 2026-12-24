CREATE TABLE support_grant (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    granted_at      TIMESTAMPTZ NOT NULL,
    -- 24 hours after the grant, or earlier when an administrator ends it.
    expires_at      TIMESTAMPTZ NOT NULL CHECK (expires_at >= granted_at)
);
CREATE INDEX idx_support_grant_expiry ON support_grant (organization_id, expires_at);
SELECT isolate_tenant('support_grant');

-- When the tracker last reported anything at all, quarantined positions included. Says nothing about where.
ALTER TABLE tracking_source ADD COLUMN last_received_at TIMESTAMPTZ;
