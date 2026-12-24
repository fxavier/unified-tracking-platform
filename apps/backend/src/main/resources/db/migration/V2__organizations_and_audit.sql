CREATE TABLE organization (
    id             UUID PRIMARY KEY,
    name           VARCHAR(200) NOT NULL,
    time_zone      VARCHAR(60) NOT NULL DEFAULT 'Africa/Maputo',
    retention_days INTEGER NOT NULL DEFAULT 90 CHECK (retention_days BETWEEN 30 AND 365),
    status         VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE member (
    organization_id UUID NOT NULL REFERENCES organization (id),
    user_id         UUID NOT NULL,
    role            VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'OPERATOR', 'VIEWER')),
    all_entities    BOOLEAN NOT NULL DEFAULT false,
    PRIMARY KEY (organization_id, user_id)
);

-- No foreign key to tracked entities: the record of an erasure must outlive the entity.
CREATE TABLE audit_event (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    actor_id        UUID,
    action          VARCHAR(60) NOT NULL,
    entity_id       UUID,
    period          TSTZRANGE,
    purpose         VARCHAR(40),
    occurred_at     TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_audit_event_time ON audit_event (organization_id, occurred_at DESC, id DESC);

-- The application can add audit records but never change or remove them.
REVOKE UPDATE, DELETE ON audit_event FROM utp_app;

-- Called by every migration that creates a tenant table.
CREATE FUNCTION isolate_tenant(tenant_table regclass) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', tenant_table);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', tenant_table);
    EXECUTE format($p$CREATE POLICY tenant_isolation ON %s
        USING (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
        WITH CHECK (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$p$, tenant_table);
END $$;

SELECT isolate_tenant('member'), isolate_tenant('audit_event');
