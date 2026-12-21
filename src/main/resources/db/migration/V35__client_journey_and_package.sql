-- The client card's stages become the client's path (знайомство → договір → підготовка → ведемо →
-- пауза / завершили), walked once, and the card gains the client's package: what the agency does
-- for them each month, how they pay and from which day their month runs. The month's checklist is
-- built from the package; a mark is one ticked item of one cycle.
UPDATE client SET stage = CASE
    WHEN status = 'ARCHIVED' THEN 'FINISHED'
    WHEN stage IN ('WORK_STARTED', 'REPORT') THEN 'ACTIVE'
    WHEN stage IN ('ESTIMATE', 'PAYMENT') THEN 'CONTRACT'
    WHEN status = 'ACTIVE' THEN 'ACTIVE'
    ELSE 'PREPARATION'
END;
ALTER TABLE client ALTER COLUMN stage SET DEFAULT 'INTRO';

ALTER TABLE client ADD COLUMN pkg_smm BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE client ADD COLUMN pkg_shoot BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE client ADD COLUMN pkg_target BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE client ADD COLUMN posts_per_month INTEGER;
ALTER TABLE client ADD COLUMN stories_per_month INTEGER;
ALTER TABLE client ADD COLUMN reels_per_month INTEGER;
ALTER TABLE client ADD COLUMN payment_terms VARCHAR(16) NOT NULL DEFAULT 'ADVANCE';
ALTER TABLE client ADD COLUMN cycle_start_day INTEGER NOT NULL DEFAULT 1;

CREATE TABLE client_month_mark (
    id           UUID PRIMARY KEY,
    owner_id     UUID NOT NULL,
    client_id    UUID NOT NULL REFERENCES client (id) ON DELETE CASCADE,
    cycle_start  DATE NOT NULL,
    item_key     VARCHAR(16) NOT NULL,
    done_by_name VARCHAR(255),
    done_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_client_month_mark UNIQUE (client_id, cycle_start, item_key)
);
CREATE INDEX idx_client_month_mark_owner_client ON client_month_mark (owner_id, client_id, cycle_start);
