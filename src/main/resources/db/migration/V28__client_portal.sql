-- Client cabinet: a private link per client that opens their content plan and
-- ad results without an account, plus what the client answers on a post.
CREATE TABLE client_portal_link (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL UNIQUE REFERENCES client (id) ON DELETE CASCADE,
    token VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL
);

ALTER TABLE post ADD COLUMN caption TEXT;
ALTER TABLE post ADD COLUMN client_decision VARCHAR(32);
ALTER TABLE post ADD COLUMN client_comment VARCHAR(2000);
ALTER TABLE post ADD COLUMN client_decided_at TIMESTAMPTZ;
