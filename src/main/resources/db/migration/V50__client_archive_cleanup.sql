-- Diana, Dec 27: a client the agency stopped working with («Архів») keeps its posts, photos, videos
-- and files for 30 days, then Vedy deletes them; the owner hears 7 days before. Money records stay.
ALTER TABLE client ADD COLUMN archived_at TIMESTAMPTZ;
ALTER TABLE client ADD COLUMN archive_warned_at TIMESTAMPTZ;
ALTER TABLE client ADD COLUMN archive_cleared_at TIMESTAMPTZ;
-- Clients already in the archive start their 30 days now, so nothing goes the day this ships.
UPDATE client SET archived_at = now() WHERE status = 'ARCHIVED';
