-- The owner's choice in «Сповіщення в Telegram»: notices about every client of the account (TRUE,
-- as before) or only about clients where she is on the client's team. Everyone else only ever
-- gets notices about the clients they are on.
ALTER TABLE user_account ADD COLUMN tg_all_clients BOOLEAN NOT NULL DEFAULT TRUE;
