-- After /feedback in the bot, the person's next message is taken as their review until this time.
ALTER TABLE user_account ADD COLUMN telegram_feedback_until TIMESTAMPTZ;
