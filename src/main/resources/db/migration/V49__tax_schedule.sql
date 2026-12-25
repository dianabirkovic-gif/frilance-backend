-- How the owner pays: MONTHLY (default) or QUARTERLY in advance (Diana, Dec 25).
ALTER TABLE user_account ADD COLUMN tax_schedule VARCHAR(20);
