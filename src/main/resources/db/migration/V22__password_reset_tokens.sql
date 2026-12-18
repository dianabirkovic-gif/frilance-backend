-- Self-service password reset (see freelance-all/new-requirements.md, "Self-service
-- sign-up and password reset"). Only a SHA-256 hash of each one-time token is
-- stored, so a database leak does not hand out working reset links. A token is
-- single-use (used_at) and short-lived (expires_at); requesting a new one does
-- not invalidate older ones until one of them is used.
CREATE TABLE password_reset_token (
    id          UUID PRIMARY KEY,
    user_id     UUID        NOT NULL REFERENCES user_account (id) ON DELETE CASCADE,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_password_reset_token_user ON password_reset_token (user_id, created_at);
