-- Diana, Dec 29: an event with a client (a Zoom, a meeting) can be shown in that client's cabinet,
-- with the link to join, and the client gets the hour-before Telegram reminder too.
ALTER TABLE event_log_entry ADD COLUMN show_to_client BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE event_log_entry ADD COLUMN meeting_url VARCHAR(500);

CREATE INDEX idx_event_log_entry_client_shown
    ON event_log_entry (owner_id, client_id, occurred_at) WHERE show_to_client;
