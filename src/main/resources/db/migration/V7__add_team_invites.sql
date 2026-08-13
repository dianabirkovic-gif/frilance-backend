-- FR-02/FR-03 (Team module, see freelance-all/new-requirements.md #6-8):
-- individual invited accounts for PM/SMM/Targetolog, ahead of the SRS's
-- shared-team-password baseline for those roles.

-- Existing rows (self-registered via FR-01) are all real, already-usable
-- accounts, so they default to ACTIVE. Newly invited accounts are created
-- with status INVITED until the invitee claims them (sets their own
-- password) via POST /api/v1/auth/claim-invite.
ALTER TABLE user_account
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE';

-- Links the dashboard's team-workload read-model row to the real login
-- identity for members added through the invite flow. Nullable: the
-- existing demo-seeded team_member rows (V2) have no corresponding
-- user_account and are left as-is.
ALTER TABLE team_member
    ADD COLUMN user_id UUID REFERENCES user_account (id);
CREATE UNIQUE INDEX idx_team_member_user_id ON team_member (user_id) WHERE user_id IS NOT NULL;
