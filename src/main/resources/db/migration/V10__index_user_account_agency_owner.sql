-- agency_owner_id is the Team module's tenant-scoping key (UserAccount.tenantId),
-- and findByAgencyOwnerId is the read path behind GET /api/v1/team plus every
-- tenant-scoped account lookup the module does. Every other tenant-scoped table
-- has had this index since V1; user_account was missed, leaving the one table
-- that grows with every tenant's every member to a sequential scan.
--
-- Partial: an owner/freelancer's own row has agency_owner_id NULL (they are the
-- tenant), and nothing ever queries for those by this column.
CREATE INDEX idx_user_account_agency_owner_id
    ON user_account (agency_owner_id)
    WHERE agency_owner_id IS NOT NULL;
