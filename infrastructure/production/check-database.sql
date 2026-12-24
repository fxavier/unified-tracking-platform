-- Fails when the database would let UTP see across organizations. The same checks as TenantIsolationTests, for the real
-- database. Run it as utp_app, after the first start.
\set ON_ERROR_STOP on
DO $$
DECLARE problems text;
    -- What isolate_tenant (migration V2) creates, as PostgreSQL prints it.
    only_this_organization CONSTANT text := $q$(organization_id = (NULLIF(current_setting('app.tenant_id'::text, true), ''::text))::uuid)$q$;
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = current_user AND (rolname <> 'utp_app' OR rolsuper OR rolbypassrls)) THEN
        RAISE EXCEPTION '% can bypass row-level security', current_user;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_auth_members WHERE member = (SELECT oid FROM pg_roles WHERE rolname = current_user)) THEN
        RAISE EXCEPTION '% has the rights of another role', current_user;
    END IF;
    SELECT string_agg(c.relname, ', ') INTO problems FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relowner = (SELECT oid FROM pg_roles WHERE rolname = current_user);
    IF problems IS NOT NULL THEN RAISE EXCEPTION '% owns %', current_user, problems; END IF;
    SELECT string_agg(c.relname, ', ') INTO problems FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'organization_id' AND NOT a.attisdropped
        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
            AND (NOT (c.relrowsecurity AND c.relforcerowsecurity)
                OR NOT EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = c.relname)
                -- The database allows whatever any one policy allows.
                OR EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = c.relname
                    AND (p.qual IS DISTINCT FROM only_this_organization OR p.with_check IS DISTINCT FROM only_this_organization)))
            AND c.relname <> 'source_directory';
    IF problems IS NOT NULL THEN RAISE EXCEPTION 'row-level security does not isolate %', problems; END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_class WHERE relname = 'member' AND relrowsecurity) THEN RAISE EXCEPTION 'UTP has no tables yet'; END IF;
    -- No organization is set, so nothing may be visible.
    IF EXISTS (SELECT 1 FROM member) THEN RAISE EXCEPTION 'members are visible without an organization'; END IF;
END $$;
SELECT 'The database keeps organizations apart.';
