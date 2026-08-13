-- Per-member section access (see freelance-all/new-requirements.md #10,
-- which supersedes #8's "access is role-based only, the matrix is a
-- read-only view"). The agency owner now picks None/Read/Full per section
-- for each member they invite, and can change it afterwards.

-- Hangs off user_account rather than carrying its own owner_id: like
-- invite_token_hash, this is a property of a login identity, not tenant
-- data. The tenant boundary is still user_account.agency_owner_id — a grant
-- is only ever reachable through the account it belongs to. The (user_id,
-- section) primary key doubles as the lookup index, so no separate index is
-- needed.
CREATE TABLE member_access (
    user_id UUID NOT NULL REFERENCES user_account (id) ON DELETE CASCADE,
    section VARCHAR(16) NOT NULL,
    level VARCHAR(16) NOT NULL,
    PRIMARY KEY (user_id, section)
);

-- Backfill: every existing account gets an explicit row per section, since
-- an absent grant reads as NONE (see MemberAccess) and silently locking
-- existing members out would be a regression. Levels mirror what each role
-- could actually do before this migration, and match
-- RoleAccessPolicy.DEFAULT_ACCESS — keep the two in sync if either changes:
--   OWNER / FREELANCER  — own their tenant, full access everywhere.
--   PROJECT_MANAGER     — clients + content plan (no finance, per FR-03).
--   SMM                 — clients (only the ones assigned to them, which
--                         RoleAccessPolicy.allClients still enforces) and
--                         the content plan they actually work in.
--   TARGETOLOGIST       — same client scoping, plus target instead of content.
INSERT INTO member_access (user_id, section, level)
SELECT u.id,
       s.section,
       CASE
           WHEN u.role IN ('OWNER', 'FREELANCER') THEN 'FULL'
           WHEN u.role = 'PROJECT_MANAGER' AND s.section IN ('CLIENTS', 'CONTENT') THEN 'FULL'
           WHEN u.role = 'SMM' AND s.section IN ('CLIENTS', 'CONTENT') THEN 'FULL'
           WHEN u.role = 'TARGETOLOGIST' AND s.section IN ('CLIENTS', 'TARGET') THEN 'FULL'
           ELSE 'NONE'
       END
FROM user_account u
CROSS JOIN (VALUES ('CLIENTS'), ('CONTENT'), ('TARGET'), ('FINANCE'), ('ANALYTICS')) AS s (section);
