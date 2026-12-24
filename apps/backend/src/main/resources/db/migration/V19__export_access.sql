-- Whose access decides whether the link still works: the member who made the export, or the administrator who was sent a
-- privacy export that UTP's staff made. One of them is always set, except by the version before this one, whose files
-- nobody can download: they are gone after a day.
ALTER TABLE export_file
    ADD COLUMN made_by UUID,
    ADD COLUMN sent_to UUID,
    ADD CHECK (num_nonnulls(made_by, sent_to) <= 1);
