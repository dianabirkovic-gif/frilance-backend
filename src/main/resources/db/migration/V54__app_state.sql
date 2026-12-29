-- Small facts the server remembers about itself between restarts. First use: which Telegram bot
-- the saved chats belong to, so switching to a new bot can reset them (the new bot can't write
-- to chats that only started the old one).
CREATE TABLE app_state (
    state_key   VARCHAR(100) PRIMARY KEY,
    state_value VARCHAR(500) NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
