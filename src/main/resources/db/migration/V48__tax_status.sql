-- The owner's tax status for the tax helper in «Фінанси» (Diana, Dec 24): FOP2, FOP3, FOP3_VAT or OTHER.
-- Null: not chosen, the tax reserve follows the manual percent in «Ціль на місяць».
ALTER TABLE user_account ADD COLUMN tax_status VARCHAR(20);
