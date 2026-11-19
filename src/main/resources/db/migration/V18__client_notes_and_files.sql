-- Client card: shared notes and uploaded files (see new-requirements #30).
--
-- Both hang off `client` and carry `owner_id` like every tenant table. They die
-- with the client (ON DELETE CASCADE) — but a file's *bytes* live outside the
-- database, so ClientService deletes those itself before the row goes.
--
-- `author_name` / `uploaded_by_name` are denormalized, as `post` does it: the
-- row keeps saying who wrote it after that account is revoked, and the list
-- renders without joining accounts. The user id is a plain column, not a
-- foreign key, for the same reason — revoking a member must not delete or
-- orphan what they wrote.

CREATE TABLE client_note (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    author_id UUID NOT NULL,
    author_name VARCHAR(255) NOT NULL,
    body VARCHAR(5000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_client_note_owner_client ON client_note (owner_id, client_id, created_at DESC);

CREATE TABLE client_file (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    uploaded_by_id UUID NOT NULL,
    uploaded_by_name VARCHAR(255) NOT NULL,
    -- What the user called it. Shown and offered back on download; NEVER used to
    -- build a path — the bytes are stored under `storage_key`, a random UUID.
    original_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL,
    storage_key VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_client_file_owner_client ON client_file (owner_id, client_id, created_at DESC);
