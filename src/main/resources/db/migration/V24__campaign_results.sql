-- Sales and revenue of a campaign over a period (a week, a month), entered when
-- the client reports them. Ad numbers stay daily in `target_campaign_stat`; what
-- the client sold is rarely known per day, so it gets its own period rows.
--
-- In the analysis a row counts on its `period_to` date: it is reported at the end
-- of the period it covers.
CREATE TABLE target_campaign_result (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    campaign_id UUID NOT NULL REFERENCES target_campaign (id) ON DELETE CASCADE,
    period_from DATE NOT NULL,
    period_to DATE NOT NULL,
    sales BIGINT NOT NULL DEFAULT 0,
    revenue NUMERIC(14, 2) NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_target_campaign_result_period CHECK (period_to >= period_from),
    CONSTRAINT ck_target_campaign_result_nonneg CHECK (sales >= 0 AND revenue >= 0)
);

CREATE INDEX idx_target_campaign_result_owner_to ON target_campaign_result (owner_id, period_to);
CREATE INDEX idx_target_campaign_result_campaign ON target_campaign_result (campaign_id);
