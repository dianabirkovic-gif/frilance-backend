-- Trash for clients: deleting a client no longer erases it, it moves it here for a while.
--
-- `deleted_at` is the whole mechanism: a client with it set is hidden from every read (the
-- entity filters it out, see `Client`), and everything that hangs off it — posts, campaigns,
-- statistics, creatives, files, notes, tasks, staffing — is simply left where it is. Restoring
-- clears the column and the client comes back exactly as it was; nothing has to be rebuilt.
--
-- The rows are removed for good only by an explicit "delete permanently", by emptying the
-- trash, or by the daily purge once a client has been here longer than `app.trash.retention-days`.
-- Until then the stored bytes of its files and creatives stay on disk.
--
-- `deleted_by_name` is denormalized so the trash can say who deleted a client even after that
-- member has been revoked.
ALTER TABLE client ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE client ADD COLUMN deleted_by_id UUID;
ALTER TABLE client ADD COLUMN deleted_by_name VARCHAR(255);

-- The trash screen and the purge read only the deleted rows, which are few.
CREATE INDEX idx_client_trashed ON client (owner_id, deleted_at) WHERE deleted_at IS NOT NULL;
