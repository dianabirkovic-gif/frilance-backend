-- Target section: the targetologist's task board, one task per piece of work
-- on one client (creatives, launch, optimisation, report).
--
-- Hangs off `client` and carries `owner_id` like every tenant table. Tasks die
-- with the client (ON DELETE CASCADE) — there are no bytes outside the database.
--
-- `client_name` is denormalized like `post.client_name` and refreshed on write.
-- `author_*` is a historical fact (who created it), never refreshed, and the
-- user id is a plain column rather than a foreign key so revoking a member
-- neither deletes nor orphans what they wrote.
CREATE TABLE target_task (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    client_name VARCHAR(255) NOT NULL,
    kind VARCHAR(32) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description VARCHAR(2000),
    due_date DATE,
    status VARCHAR(32) NOT NULL,
    author_id UUID,
    author_name VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_target_task_owner_client ON target_task (owner_id, client_id, status);
CREATE INDEX idx_target_task_owner_due ON target_task (owner_id, due_date);
