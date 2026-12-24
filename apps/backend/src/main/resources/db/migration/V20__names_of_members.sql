-- Of the member who did it, as they were called then. Part of the record, so it stays when they leave the organization
-- and goes when the record does. TEXT, because a name longer than the column would stop its owner from working.
ALTER TABLE audit_event ADD COLUMN member_name TEXT;
-- The same for UTP's staff.
ALTER TABLE audit_event ALTER COLUMN staff_name TYPE TEXT;
