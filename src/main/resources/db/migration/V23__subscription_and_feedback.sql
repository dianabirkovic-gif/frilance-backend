-- Plans, free trial and the review bonus (freelance-all/new-requirements.md, "Plans,
-- trial and review bonus"). One row per tenant: owner_id is the freelancer's or the
-- agency owner's own user id, so every member of an agency shares one subscription.
-- No payment provider is connected yet: paid_until stays empty until one is, and
-- nothing is blocked when access runs out (see SubscriptionService).
CREATE TABLE subscription (
    owner_id                UUID PRIMARY KEY REFERENCES user_account (id) ON DELETE CASCADE,
    plan                    VARCHAR(20) NOT NULL,
    trial_ends_at           TIMESTAMPTZ NOT NULL,
    paid_until              TIMESTAMPTZ,
    review_bonus_granted_at TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL
);

-- Reviews left from inside the app. The first one per tenant earns the review bonus.
CREATE TABLE feedback (
    id          UUID PRIMARY KEY,
    user_id     UUID          NOT NULL REFERENCES user_account (id) ON DELETE CASCADE,
    owner_id    UUID          NOT NULL,
    text        VARCHAR(4000) NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL
);

CREATE INDEX idx_feedback_user ON feedback (user_id, created_at);
