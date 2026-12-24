-- «Файли» on the client card: named links (brief, Google Photos, Canva, a doc) beside the small
-- uploads, so big folders stay where they live and the server keeps only what is small (Diana, Dec 24).
CREATE TABLE client_link (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    url VARCHAR(2000) NOT NULL,
    added_by_id UUID NOT NULL,
    added_by_name VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_client_link_owner_client ON client_link (owner_id, client_id, created_at DESC);
