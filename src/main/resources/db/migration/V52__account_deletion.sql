-- «Видалити акаунт» (Apple App Store guideline 5.1.1(v), terms §9): the account
-- closes at once and is purged 30 days later. Until then the address the person
-- signed in with is kept here, out of the unique email column, so they can
-- register again straight away and support can still undo a mistake.
ALTER TABLE user_account ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE user_account ADD COLUMN deleted_email VARCHAR(255);

CREATE INDEX idx_user_account_deleted_at ON user_account (deleted_at) WHERE deleted_at IS NOT NULL;
