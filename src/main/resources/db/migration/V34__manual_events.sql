-- Events the team adds by hand («Подія»: a Zoom call, a photo shoot, a meeting), kept in the same
-- ledger as the events the app writes itself. kind is null for those; created_by says who may delete one.
ALTER TABLE event_log_entry ADD COLUMN kind VARCHAR(16);
ALTER TABLE event_log_entry ADD COLUMN created_by UUID;
CREATE INDEX idx_event_log_owner_tag_occurred ON event_log_entry (owner_id, tag, occurred_at);
