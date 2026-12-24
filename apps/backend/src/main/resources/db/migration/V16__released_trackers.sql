-- A revoked tracker keeps its entry until someone registers it again, because what it recorded before may still arrive.
ALTER TABLE source_directory
    ADD COLUMN revoked_at     TIMESTAMPTZ,
    -- What was recorded earlier belongs to another organization. Null when no other had the tracker before.
    ADD COLUMN available_from TIMESTAMPTZ;
