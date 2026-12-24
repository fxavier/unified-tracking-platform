-- Replaces the status, which never said since when.
ALTER TABLE organization
    DROP COLUMN status,
    ADD COLUMN suspended_at     TIMESTAMPTZ,
    -- Kept, because positions recorded during a suspension may still arrive after it.
    ADD COLUMN past_suspensions TSTZMULTIRANGE NOT NULL DEFAULT '{}';

-- UTP's own staff are not members, so only their name tells an organization who they are.
ALTER TABLE audit_event ADD COLUMN staff_name VARCHAR(200);

-- A link sent by email has to last longer than one shown on the screen.
ALTER TABLE export_file ADD COLUMN link_expires_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE export_file ALTER COLUMN link_expires_at DROP DEFAULT;
