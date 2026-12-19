-- «Новий запит»: a client asks the agency for something from their cabinet (urgent or not), and
-- the team works it as a task. «Домовленості»: what the agency and the client agreed on, written
-- by the agency and shown to the client read-only.
CREATE TABLE client_request (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    details VARCHAR(4000),
    urgent BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    done_at TIMESTAMPTZ
);
CREATE INDEX idx_client_request_owner_client ON client_request (owner_id, client_id);
CREATE INDEX idx_client_request_owner_status ON client_request (owner_id, status);

CREATE TABLE client_agreement (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL UNIQUE REFERENCES client (id) ON DELETE CASCADE,
    text VARCHAR(4000) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
