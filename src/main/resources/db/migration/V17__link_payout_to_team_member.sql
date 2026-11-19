-- «Моя зп»: a team member sees only their own pay. A PAYOUT used to name its
-- recipient as free text (`counterparty`: 'Оксана (SMM)'), which cannot be
-- matched to a login — so the pay a member is allowed to see could not be
-- told apart from anyone else's.
--
-- `recipient_user_id` ties a payout to the account that receives it. Nullable:
-- every existing payout, and any payout to somebody who has no login (an
-- outside contractor), stays free text and is visible only in the agency
-- register to those holding the Finance grant.
--
-- ON DELETE SET NULL, not CASCADE: revoking a member deletes their account
-- (TeamService#revoke), and that must not erase the money that was paid. The
-- row survives with the name it was filed under in `counterparty`.
ALTER TABLE finance_entry ADD COLUMN recipient_user_id UUID REFERENCES user_account (id) ON DELETE SET NULL;

-- «Моя зп» reads one member's payouts for one month inside one tenant.
CREATE INDEX idx_finance_entry_owner_recipient_date ON finance_entry (owner_id, recipient_user_id, entry_date);
