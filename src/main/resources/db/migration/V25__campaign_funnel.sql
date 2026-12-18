-- Which funnel from the library a campaign follows, and whether it worked.
-- The library itself lives in the app (funnel_key is its stable id), so a
-- funnel can be renamed without touching campaigns.
ALTER TABLE target_campaign
    ADD COLUMN funnel_key VARCHAR(64),
    ADD COLUMN funnel_outcome VARCHAR(16),
    ADD COLUMN funnel_note VARCHAR(500);

ALTER TABLE target_campaign
    ADD CONSTRAINT target_campaign_funnel_outcome_check
        CHECK (funnel_outcome IS NULL OR funnel_outcome IN ('WORKED', 'PARTLY', 'FAILED'));
