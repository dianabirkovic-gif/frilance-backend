-- FR-09 (Фінанси). `finance_entry` existed only to feed the dashboard's finance
-- strip: a type, an amount and a date were enough to sum three totals. The
-- module's own screen (finances.html) renders each row as an *operation* —
-- what it was for, whose it was, whether it has been paid — so the register
-- needs the fields the mockup's table and detail drawer show.
--
-- One table for incomes, expenses, payouts and tax, per DESIGN_SYSTEM.md 12.7:
-- the register "поєднує доходи й витрати в одному реєстрі (як і в реальному
-- бухгалтерському сенсі)", and the owner's default view is all of it together.

-- What the operation was. Existing rows have no title of their own, so they
-- are backfilled from their type through a default that is then dropped — the
-- column is required from here on, not defaulted (same shape as V11).
ALTER TABLE finance_entry ADD COLUMN title VARCHAR(255) NOT NULL DEFAULT '';
UPDATE finance_entry SET title = CASE type
    WHEN 'INCOME'  THEN 'Надходження'
    WHEN 'EXPENSE' THEN 'Витрата'
    WHEN 'PAYOUT'  THEN 'Виплата команді'
    WHEN 'TAX'     THEN 'Резерв на податки'
    ELSE 'Операція'
END WHERE title = '';
ALTER TABLE finance_entry ALTER COLUMN title DROP DEFAULT;

-- The second line of the table row («Щомісячний SMM-супровід»). Optional:
-- plenty of operations are fully described by their title.
ALTER TABLE finance_entry ADD COLUMN description VARCHAR(500);

-- Which client the money is about, when it is about one — a tax reserve or a
-- team payout is not. `client_name` is denormalized exactly as `post` does it,
-- so the register renders without joining the clients module; FinanceService
-- refreshes it on every write.
--
-- ON DELETE SET NULL, not CASCADE: deleting a client must not erase the money
-- that moved. The operation survives with the name it was filed under.
ALTER TABLE finance_entry ADD COLUMN client_id UUID REFERENCES client (id) ON DELETE SET NULL;
ALTER TABLE finance_entry ADD COLUMN client_name VARCHAR(255);

-- «Клієнт / отримувач» for the rows that have no client row behind them:
-- 'Оксана (SMM)' for a payout, 'Meta Ads' for an ad budget. Free text on
-- purpose — the counterparty of an expense is not a modelled entity here.
ALTER TABLE finance_entry ADD COLUMN counterparty VARCHAR(255);

-- Two stored states, not the mockup's three. «Прострочено» is PENDING past
-- its due date and is derived on read (FinanceEntry#isOverdue) — a stored
-- OVERDUE would need a nightly job to become true and would be a lie until it
-- ran. Existing rows are money that already moved, so they are PAID.
ALTER TABLE finance_entry ADD COLUMN payment_status VARCHAR(32) NOT NULL DEFAULT 'PAID';
ALTER TABLE finance_entry ALTER COLUMN payment_status DROP DEFAULT;

-- Спосіб оплати. Backfilled per type the way the mockup labels each kind of
-- row: invoices are billed, payouts are transferred, the rest goes on the
-- agency card.
ALTER TABLE finance_entry ADD COLUMN payment_method VARCHAR(32) NOT NULL DEFAULT 'AGENCY_CARD';
UPDATE finance_entry SET payment_method = CASE type
    WHEN 'INCOME' THEN 'INVOICE'
    WHEN 'PAYOUT' THEN 'BANK_TRANSFER'
    ELSE 'AGENCY_CARD'
END;
ALTER TABLE finance_entry ALTER COLUMN payment_method DROP DEFAULT;

-- `entry_date` is «Дата виставлення»; this is «Термін оплати». Null when
-- nothing is owed — an expense already paid has no deadline, and a null due
-- date is also what keeps such a row from ever reading as overdue.
ALTER TABLE finance_entry ADD COLUMN due_date DATE;

-- Рахунок #0142. Free text, not a sequence: FR-17 (invoice generation) is
-- unbuilt, so this records the number an invoice was sent under rather than
-- claiming to allocate it.
ALTER TABLE finance_entry ADD COLUMN invoice_number VARCHAR(32);

-- The register reads one month at a time and the «Клієнт» filter narrows it.
-- The existing (owner_id, entry_date) index doesn't cover the client filter.
CREATE INDEX idx_finance_entry_owner_client_date ON finance_entry (owner_id, client_id, entry_date);
