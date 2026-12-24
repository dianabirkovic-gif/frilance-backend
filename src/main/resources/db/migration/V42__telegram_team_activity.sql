-- The owner's Telegram notice about what the team does with posts (a new post, one sent to the
-- client, one published). On by default; switched in «Сповіщення в Telegram». Owner's row only.
ALTER TABLE user_account ADD COLUMN tg_team_activity BOOLEAN NOT NULL DEFAULT TRUE;
