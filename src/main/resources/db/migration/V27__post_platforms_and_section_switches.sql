-- Where each publication goes out (cross-posting): one post, several networks.
-- Existing rows get the network their type already implies.
ALTER TABLE post ADD COLUMN platforms VARCHAR(200) NOT NULL DEFAULT 'INSTAGRAM';
UPDATE post SET platforms = 'TIKTOK' WHERE type = 'TIKTOK';

-- Sections a tenant (agency owner or freelancer) has switched off for
-- everyone in it, e.g. 'TARGET' for an SMM-only freelancer. Stored on the
-- tenant owner's own row; empty means every section is on.
ALTER TABLE user_account ADD COLUMN disabled_sections VARCHAR(200) NOT NULL DEFAULT '';
