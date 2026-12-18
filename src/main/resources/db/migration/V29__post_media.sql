-- Pictures and videos attached to a post, so the client sees the post itself
-- in their cabinet and not only its text. Bytes live in file storage under
-- storage_key; the row goes with its post.
CREATE TABLE post_media (
    id            UUID PRIMARY KEY,
    owner_id      UUID         NOT NULL,
    post_id       UUID         NOT NULL REFERENCES post (id) ON DELETE CASCADE,
    client_id     UUID         NOT NULL,
    kind          VARCHAR(16)  NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    content_type  VARCHAR(100) NOT NULL,
    size_bytes    BIGINT       NOT NULL,
    storage_key   VARCHAR(100) NOT NULL,
    position      INT          NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_post_media_post ON post_media (post_id);
CREATE INDEX idx_post_media_owner_client ON post_media (owner_id, client_id);
