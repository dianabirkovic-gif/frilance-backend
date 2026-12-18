-- Payment reminders.
-- When the team last e-mailed the client about this invoice: the button waits a day between two reminders.
ALTER TABLE finance_entry ADD COLUMN client_reminded_at TIMESTAMPTZ;

-- How the client pays (IBAN, card, ФОП details). Shown in the client cabinet and in the reminder mail.
-- Read only from the tenant owner's row, like disabled_sections.
ALTER TABLE user_account ADD COLUMN payment_details VARCHAR(2000);

-- The owner's morning mail about unpaid invoices; on by default.
ALTER TABLE user_account ADD COLUMN payment_reminder_emails BOOLEAN NOT NULL DEFAULT TRUE;
