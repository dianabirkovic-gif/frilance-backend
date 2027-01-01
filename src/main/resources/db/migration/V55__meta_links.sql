-- Meta (Facebook/Instagram) stats, stage 1 (Diana, Dec 30: «Так, 2–5 січня»): which ad account and
-- which Instagram account belong to a client, and which Meta campaign a Таргет campaign mirrors.
ALTER TABLE client ADD COLUMN meta_ad_account_id VARCHAR(40);
ALTER TABLE client ADD COLUMN instagram_account_id VARCHAR(40);
ALTER TABLE target_campaign ADD COLUMN meta_campaign_id VARCHAR(40);
CREATE UNIQUE INDEX ux_target_campaign_meta ON target_campaign (owner_id, meta_campaign_id)
    WHERE meta_campaign_id IS NOT NULL;
