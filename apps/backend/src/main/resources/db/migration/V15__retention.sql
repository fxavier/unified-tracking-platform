-- One row for each completed run, so that a missed one shows.
CREATE TABLE retention_run (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    completed_at    TIMESTAMPTZ NOT NULL,
    -- How many rows went, by kind. {"position": 8640}
    deleted         JSONB NOT NULL
);
CREATE INDEX idx_retention_run_completed ON retention_run (organization_id, completed_at DESC);
SELECT isolate_tenant('retention_run');

-- The application still cannot delete audit records. It can only ask for this, which decides by itself what is old
-- enough, using the database's clock and not a value from outside.
CREATE FUNCTION delete_expired_audit_events(batch INTEGER) RETURNS INTEGER
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, public, pg_temp AS $$
    WITH gone AS (
        DELETE FROM public.audit_event WHERE id IN (
            SELECT id FROM public.audit_event
            WHERE organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid
              AND occurred_at < now() - interval '2 years'
            LIMIT batch)
        RETURNING 1)
    SELECT count(*)::integer FROM gone
$$;
REVOKE EXECUTE ON FUNCTION delete_expired_audit_events(INTEGER) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION delete_expired_audit_events(INTEGER) TO utp_app;
