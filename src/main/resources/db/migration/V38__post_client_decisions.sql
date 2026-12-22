-- Every answer from the client's cabinet on a post, not only the last one: who approved and who
-- asked for changes, with the comment, so the team and the client see the whole conversation.
CREATE TABLE post_client_decision (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    post_id UUID NOT NULL REFERENCES post (id) ON DELETE CASCADE,
    decision VARCHAR(32) NOT NULL,
    comment VARCHAR(2000),
    decided_by VARCHAR(200),
    decided_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_post_client_decision_post ON post_client_decision (owner_id, post_id, decided_at);

-- The answers given before this table existed: the last one per post is all that was kept.
INSERT INTO post_client_decision (id, owner_id, post_id, decision, comment, decided_by, decided_at)
SELECT gen_random_uuid(), owner_id, id, client_decision, client_comment, client_decided_by, client_decided_at
FROM post
WHERE client_decision IS NOT NULL AND client_decided_at IS NOT NULL;
