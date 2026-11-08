-- FR-08 (Контент-план). The post table existed only to feed the dashboard's
-- weekly strip (client, title, date, status). The module's own screen adds the
-- two fields the mockup's month table shows per row: the publication type and
-- the 3-point effectiveness rating.
--
-- Existing rows predate the type, and the mockup's neutral option is a plain
-- post, so they are backfilled to POST via a default that is then dropped —
-- the column is required from here on, not defaulted.
ALTER TABLE post ADD COLUMN type VARCHAR(32) NOT NULL DEFAULT 'POST';
ALTER TABLE post ALTER COLUMN type DROP DEFAULT;

-- Nullable on purpose: "not rated yet" and "rated 0" are different answers,
-- and only a PUBLISHED post can carry a rating at all (ContentPlanService).
ALTER TABLE post ADD COLUMN rating INTEGER;

-- The content-plan screen reads one client's month at a time; the existing
-- (owner_id, scheduled_date) index doesn't cover the client filter.
CREATE INDEX idx_post_owner_client_scheduled ON post (owner_id, client_id, scheduled_date);
