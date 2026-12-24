-- When the tracker was taken out of use. Only source_directory said so, until the next registration overwrote it.
ALTER TABLE tracking_source ADD COLUMN revoked_at TIMESTAMPTZ;

-- The owner is under forced row-level security and has no organization set, so it would find no rows to update.
ALTER TABLE tracking_source NO FORCE ROW LEVEL SECURITY;
UPDATE tracking_source s SET revoked_at = d.revoked_at FROM source_directory d WHERE d.source_id = s.id;
ALTER TABLE tracking_source FORCE ROW LEVEL SECURITY;
