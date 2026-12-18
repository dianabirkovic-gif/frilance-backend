-- The dates the ads ran when the team judged the funnel: a verdict means little
-- without them, since a campaign can run for a week or for a year.
ALTER TABLE target_campaign
    ADD COLUMN funnel_from DATE,
    ADD COLUMN funnel_to DATE;

ALTER TABLE target_campaign
    ADD CONSTRAINT target_campaign_funnel_period_check
        CHECK ((funnel_from IS NULL AND funnel_to IS NULL)
            OR (funnel_from IS NOT NULL AND funnel_to IS NOT NULL AND funnel_to >= funnel_from));
