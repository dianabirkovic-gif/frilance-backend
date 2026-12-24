-- Telegram for the people in a client's cabinet (Diana, Dec 24): a post waits for approval, a daily
-- reminder while it still waits, their request is done. Each cabinet link connects its own chat.
ALTER TABLE client_portal_link ADD COLUMN tg_chat_id BIGINT;
ALTER TABLE client_portal_link ADD COLUMN tg_link_code VARCHAR(64);
ALTER TABLE client_portal_link ADD COLUMN tg_link_expires_at TIMESTAMPTZ;
CREATE UNIQUE INDEX ux_client_portal_link_tg_code ON client_portal_link (tg_link_code) WHERE tg_link_code IS NOT NULL;
CREATE INDEX idx_client_portal_link_tg_chat ON client_portal_link (tg_chat_id) WHERE tg_chat_id IS NOT NULL;

-- When the post last went to the client for approval: the daily reminder skips what came today.
ALTER TABLE post ADD COLUMN review_since TIMESTAMPTZ;
UPDATE post SET review_since = now() - interval '1 day' WHERE status = 'REVIEW';

-- Which cabinet link sent a request, so «готово» reaches that person.
ALTER TABLE client_request ADD COLUMN requested_by_link UUID;
