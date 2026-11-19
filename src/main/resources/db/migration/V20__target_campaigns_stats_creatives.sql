-- Target section, part 2: ad campaigns, their daily statistics, and the
-- creatives (images / videos) that run in them. All tenant tables (`owner_id`).
--
-- A campaign belongs to one client and dies with it (ON DELETE CASCADE); its
-- daily stat rows die with the campaign. A creative belongs to a client and may
-- be tied to a campaign; deleting the campaign only unlinks it (SET NULL) — the
-- file is still the client's. The creative's *bytes* live outside the database
-- under `storage_key`, so deleting a client removes them in code, not by cascade.

CREATE TABLE target_campaign (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    client_name VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    platform VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE,
    budget NUMERIC(14, 2),
    author_id UUID,
    author_name VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_target_campaign_owner_client ON target_campaign (owner_id, client_id);

-- One row per campaign per day, entered by hand. Counts are whole numbers and
-- money has two decimals; `revenue` is 0 when unknown (a lead-gen campaign has
-- none), so ROAS is only shown when it is positive.
CREATE TABLE target_campaign_stat (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    campaign_id UUID NOT NULL REFERENCES target_campaign (id) ON DELETE CASCADE,
    stat_date DATE NOT NULL,
    spend NUMERIC(14, 2) NOT NULL DEFAULT 0,
    impressions BIGINT NOT NULL DEFAULT 0,
    reach BIGINT NOT NULL DEFAULT 0,
    clicks BIGINT NOT NULL DEFAULT 0,
    leads BIGINT NOT NULL DEFAULT 0,
    revenue NUMERIC(14, 2) NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_target_campaign_stat_day UNIQUE (campaign_id, stat_date),
    CONSTRAINT ck_target_campaign_stat_nonneg CHECK (
        spend >= 0 AND impressions >= 0 AND reach >= 0 AND clicks >= 0 AND leads >= 0 AND revenue >= 0)
);

CREATE INDEX idx_target_campaign_stat_owner_date ON target_campaign_stat (owner_id, stat_date);

CREATE TABLE target_creative (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    client_id UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    campaign_id UUID REFERENCES target_campaign (id) ON DELETE SET NULL,
    name VARCHAR(255) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    -- What the user called the file. Shown and offered back; NEVER part of a path.
    original_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL,
    storage_key VARCHAR(64) NOT NULL UNIQUE,
    uploaded_by_id UUID,
    uploaded_by_name VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_target_creative_owner_client ON target_creative (owner_id, client_id, created_at DESC);
CREATE INDEX idx_target_creative_campaign ON target_creative (campaign_id);
