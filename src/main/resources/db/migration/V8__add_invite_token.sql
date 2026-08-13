-- Security fix (see freelance-all/new-requirements.md #6-8 follow-up): claiming
-- an invite previously required only the invitee's email, which is visible to
-- every tenant member via GET /api/v1/team — any team member could hijack any
-- other pending invite. Claiming now also requires a one-time secret token
-- generated at invite time and shown only once to the owner.
ALTER TABLE user_account
    ADD COLUMN invite_token_hash VARCHAR(255);
