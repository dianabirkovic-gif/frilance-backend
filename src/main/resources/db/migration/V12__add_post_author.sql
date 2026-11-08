-- FR-08: a publication now records who wrote it, so the content plan can say
-- whose work each card is without the reader opening it.
--
-- The author is the member who created the post, taken from the authenticated
-- principal — not a picker. A picker would need a members-lookup endpoint that
-- does not exist yet (see freelance-all/new-requirements.md #16: GET /team is
-- owner-only, so a PM or SMM could not populate one), and "who wrote this" is
-- answerable without asking anybody.
ALTER TABLE post ADD COLUMN author_id UUID;

-- Denormalized exactly like client_name: the plan renders a name per card and
-- must not join the auth module to do it. Unlike client_name it is NOT
-- refreshed on write — the author of a post is a historical fact, so a member
-- who later changes their display name keeps the name they published under.
ALTER TABLE post ADD COLUMN author_name VARCHAR(255);

-- Both nullable on purpose. Posts created before this migration have no known
-- author, and backfilling them to the tenant owner would invent an attribution
-- that never happened; the UI renders the absence instead.
CREATE INDEX idx_post_owner_author ON post (owner_id, author_id);
