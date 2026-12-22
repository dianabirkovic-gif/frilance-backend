-- Telegram: the 9:00 plan for each person, the owner's 9:00 payments notice, and a reminder an hour
-- before an event added by hand. Each can be switched off in Налаштування; all start on.
ALTER TABLE user_account ADD COLUMN tg_morning_plan BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE user_account ADD COLUMN tg_event_reminders BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE user_account ADD COLUMN tg_payments BOOLEAN NOT NULL DEFAULT TRUE;

-- When the hour-before reminder went out, so it goes out once.
ALTER TABLE event_log_entry ADD COLUMN reminded_at TIMESTAMPTZ;
CREATE INDEX idx_event_log_reminder_due ON event_log_entry (occurred_at) WHERE tag = 'EVENT' AND reminded_at IS NULL;
