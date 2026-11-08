-- FR-05: a client is staffed by a team, not by one person. `client.assignee_id`
-- held a single member; this replaces it with a set.
--
-- This is a row-scoping table, not just a display one: ClientVisibility reads
-- it to answer FR-05's "SMM бачить лише прикріплених до нього клієнтів" and
-- FR-08 restates the same rule for the content plan. Adding a member to a
-- client therefore grants them that client's data — see
-- ../freelance-all/new-requirements.md #22.
CREATE TABLE client_assignee (
    id        UUID PRIMARY KEY,
    owner_id  UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    user_id   UUID NOT NULL REFERENCES user_account (id) ON DELETE CASCADE,
    CONSTRAINT uq_client_assignee UNIQUE (client_id, user_id)
);

-- owner_id is carried on the row rather than reached through client, so the
-- "who can see what" query filters by tenant without a join — every read path
-- here is on the hot path of the clients list and the content plan.
CREATE INDEX idx_client_assignee_owner_id ON client_assignee (owner_id);
CREATE INDEX idx_client_assignee_owner_user ON client_assignee (owner_id, user_id);
CREATE INDEX idx_client_assignee_client ON client_assignee (client_id);

-- Carry every current assignment over before the column goes, so nobody loses
-- sight of a client they could see a moment ago.
INSERT INTO client_assignee (id, owner_id, client_id, user_id)
SELECT gen_random_uuid(), owner_id, id, assignee_id
FROM client
WHERE assignee_id IS NOT NULL;

ALTER TABLE client DROP COLUMN assignee_id;
