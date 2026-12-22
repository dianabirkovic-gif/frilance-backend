-- «Перші кроки» on the home screen of a new account: hidden once the owner closes it. Accounts
-- that were already working before this change never see it.
ALTER TABLE user_account ADD COLUMN first_steps_hidden BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE user_account SET first_steps_hidden = TRUE;
