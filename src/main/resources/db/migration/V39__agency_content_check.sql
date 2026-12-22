-- «Перевірка в агенції»: in an agency, content goes to the owner or a project manager before the
-- client sees it. Kept on the agency owner's row and on by default (the owner can switch it off in
-- Налаштування); a freelancer has no agency and keeps only the client's approval.
ALTER TABLE user_account ADD COLUMN content_check BOOLEAN NOT NULL DEFAULT TRUE;

-- Who checks which format. No rows for a format: the owner and every project manager.
CREATE TABLE content_checker (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    post_type VARCHAR(16) NOT NULL,
    user_id UUID NOT NULL REFERENCES user_account (id) ON DELETE CASCADE,
    CONSTRAINT uq_content_checker UNIQUE (owner_id, post_type, user_id)
);

-- Every check in the agency: approved (sent to the client) or returned with a comment.
-- Only the team sees these; the client never does.
CREATE TABLE post_agency_check (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    post_id UUID NOT NULL REFERENCES post (id) ON DELETE CASCADE,
    decision VARCHAR(16) NOT NULL,
    comment VARCHAR(2000),
    checked_by UUID,
    checked_by_name VARCHAR(200),
    checked_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_post_agency_check_post ON post_agency_check (owner_id, post_id, checked_at);

-- Which formats a person on the client's side approves; null means every format.
ALTER TABLE client_portal_link ADD COLUMN approve_types VARCHAR(200);
