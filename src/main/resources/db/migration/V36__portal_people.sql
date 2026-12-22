-- A client's cabinet can have several people (owner, administrator, manager…), each with their own
-- link and their own access. The existing link becomes the client's owner's, with full access.
ALTER TABLE client_portal_link DROP CONSTRAINT IF EXISTS client_portal_link_client_id_key;
CREATE INDEX idx_client_portal_link_client ON client_portal_link (owner_id, client_id);
ALTER TABLE client_portal_link ADD COLUMN person_name VARCHAR(120);
ALTER TABLE client_portal_link ADD COLUMN person_role VARCHAR(16) NOT NULL DEFAULT 'OWNER';
ALTER TABLE client_portal_link ADD COLUMN can_approve BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE client_portal_link ADD COLUMN see_ads BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE client_portal_link ADD COLUMN see_payments BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE client_portal_link ADD COLUMN can_request BOOLEAN NOT NULL DEFAULT TRUE;

-- Who on the client's side answered a post or sent a request.
ALTER TABLE post ADD COLUMN client_decided_by VARCHAR(160);
ALTER TABLE client_request ADD COLUMN requested_by VARCHAR(160);
