-- Telegram notifications: the chat a person's notices go to, and the one-time
-- code that links it (sent back by the bot's /start).
ALTER TABLE user_account ADD COLUMN telegram_chat_id BIGINT;
ALTER TABLE user_account ADD COLUMN telegram_link_code VARCHAR(64);
ALTER TABLE user_account ADD COLUMN telegram_link_expires_at TIMESTAMPTZ;
CREATE UNIQUE INDEX ux_user_account_telegram_link_code
    ON user_account (telegram_link_code) WHERE telegram_link_code IS NOT NULL;
