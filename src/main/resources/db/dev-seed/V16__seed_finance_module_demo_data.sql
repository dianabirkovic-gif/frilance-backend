-- Demo data for the Фінанси module (FR-09), matching the design-reference
-- prototype (finances.html) so the register reads like the mockup's table.
--
-- V2 seeded this table as bare amounts on dates — enough for the dashboard's
-- three totals, unreadable as a ledger. This gives those same rows the
-- identity the module's table shows (what it was for, whose it was, how it was
-- paid) and adds the operations the mockup has that a totals-only seed had no
-- reason to carry: an overdue invoice and one still awaiting payment.
--
-- The current month's paid amounts are deliberately left untouched, so the
-- dashboard's finance strip and revenue hero keep showing what they showed.

DO $$
DECLARE
    v_owner_id         UUID := '11111111-1111-1111-1111-111111111111';
    v_month_start      DATE := date_trunc('month', CURRENT_DATE)::date;
    v_client_muse      UUID;
    v_client_kochul    UUID;
    v_client_brookside UUID;
    v_client_oliver    UUID;
BEGIN
    SELECT id INTO v_client_muse FROM client WHERE owner_id = v_owner_id AND name = 'MUSE''23';
    SELECT id INTO v_client_kochul FROM client WHERE owner_id = v_owner_id AND name = 'Kochul Interiors';
    SELECT id INTO v_client_brookside FROM client WHERE owner_id = v_owner_id AND name = 'Brookside Wellness';
    SELECT id INTO v_client_oliver FROM client WHERE owner_id = v_owner_id AND name = 'Кав''ярня «Оливер»';

    -- The eight paid invoices V2 spread across the month, given their client,
    -- their number and what they were for.
    --
    -- Keyed on (type, amount) and deliberately NOT on the date. V2's rows are
    -- dated relative to CURRENT_DATE *at the moment V2 ran*, so on any database
    -- migrated before today they sit in an earlier month than the one this
    -- migration would compute — and every date-keyed UPDATE would silently
    -- match nothing, leaving the register full of rows called «Надходження».
    -- The amounts are unique within V2's set and do not move.
    UPDATE finance_entry SET
        title = 'MUSE''23 — рахунок #0134', description = 'Щомісячний SMM-супровід',
        client_id = v_client_muse, client_name = 'MUSE''23',
        payment_method = 'CARD', invoice_number = '0134'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 18000;

    UPDATE finance_entry SET
        title = 'Kochul Interiors — рахунок #0135', description = 'Контент-продакшн',
        client_id = v_client_kochul, client_name = 'Kochul Interiors',
        payment_method = 'INVOICE', invoice_number = '0135'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 22000;

    UPDATE finance_entry SET
        title = 'Brookside Wellness — рахунок #0136', description = 'Таргетована реклама',
        client_id = v_client_brookside, client_name = 'Brookside Wellness',
        payment_method = 'INVOICE', invoice_number = '0136'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 25000;

    UPDATE finance_entry SET
        title = 'Кав''ярня «Оливер» — рахунок #0137', description = 'Запуск акаунту',
        client_id = v_client_oliver, client_name = 'Кав''ярня «Оливер»',
        payment_method = 'CARD', invoice_number = '0137'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 20000;

    UPDATE finance_entry SET
        title = 'MUSE''23 — рахунок #0138', description = 'Подієвий супровід',
        client_id = v_client_muse, client_name = 'MUSE''23',
        payment_method = 'INVOICE', invoice_number = '0138'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 28000;

    UPDATE finance_entry SET
        title = 'Kochul Interiors — рахунок #0139', description = 'Зйомка інтер''єрів',
        client_id = v_client_kochul, client_name = 'Kochul Interiors',
        payment_method = 'CARD', invoice_number = '0139'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 24000;

    UPDATE finance_entry SET
        title = 'Brookside Wellness — рахунок #0140', description = 'Ведення сторінки',
        client_id = v_client_brookside, client_name = 'Brookside Wellness',
        payment_method = 'INVOICE', invoice_number = '0140'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 26000;

    UPDATE finance_entry SET
        title = 'Кав''ярня «Оливер» — рахунок #0141', description = 'Фотоконтент для меню',
        client_id = v_client_oliver, client_name = 'Кав''ярня «Оливер»',
        payment_method = 'CARD', invoice_number = '0141'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 21200;

    -- Team payouts and the tax reserve --------------------------------------
    UPDATE finance_entry SET
        title = 'Виплата — Оксана', description = 'SMM, поточний місяць',
        counterparty = 'Оксана (SMM)', payment_method = 'BANK_TRANSFER'
        WHERE owner_id = v_owner_id AND type = 'PAYOUT' AND amount = 52400;

    UPDATE finance_entry SET
        title = 'Виплата — Іван', description = 'Таргет, поточний місяць',
        counterparty = 'Іван (таргетолог)', payment_method = 'BANK_TRANSFER'
        WHERE owner_id = v_owner_id AND type = 'PAYOUT' AND amount = 44000;

    UPDATE finance_entry SET
        title = 'Резерв на податки', description = 'ЄП + ЄСВ, поточний місяць',
        payment_method = 'BANK_TRANSFER'
        WHERE owner_id = v_owner_id AND type = 'TAX' AND amount = 18420;

    UPDATE finance_entry SET
        title = 'MUSE''23 — рахунок #0128', description = 'Підсумок минулого місяця',
        client_id = v_client_muse, client_name = 'MUSE''23',
        payment_method = 'INVOICE', invoice_number = '0128'
        WHERE owner_id = v_owner_id AND type = 'INCOME' AND amount = 163900;

    -- The operations the mockup has and a totals-only seed did not need -----
    --
    -- Neither invoice is PAID, so neither counts toward «Дохід»: the stat
    -- cards sum money that actually moved, which is why the mockup's own
    -- ₴184 200 excludes the ₴41 000 sitting in its table. The overdue one is
    -- overdue because its due date has passed while it is still PENDING —
    -- nothing stores that word. It is also dated to *last* month on purpose:
    -- the register carries an unpaid overdue invoice forward into every month
    -- until it is settled, which is the mockup's own «28 черв» row sitting in
    -- a July table (FinanceService#getFinance).
    INSERT INTO finance_entry (id, owner_id, type, amount, currency, entry_date, title, description,
                               client_id, client_name, counterparty, payment_status, payment_method,
                               due_date, invoice_number) VALUES
        (gen_random_uuid(), v_owner_id, 'INCOME', 18000, 'UAH', v_month_start - 3,
         'Кав''ярня «Оливер» — рахунок #0143', 'Кошторис на запуск',
         v_client_oliver, 'Кав''ярня «Оливер»', NULL, 'PENDING', 'INVOICE',
         v_month_start - 1, '0143'),

        (gen_random_uuid(), v_owner_id, 'INCOME', 41000, 'UAH', v_month_start + 2,
         'Brookside Wellness — рахунок #0144', 'Таргетована реклама, поточний місяць',
         v_client_brookside, 'Brookside Wellness', NULL, 'PENDING', 'INVOICE',
         v_month_start + 40, '0144'),

        (gen_random_uuid(), v_owner_id, 'EXPENSE', 3400, 'UAH', v_month_start,
         'Рекламний бюджет — MUSE''23', 'Meta Ads',
         v_client_muse, 'MUSE''23', 'Meta Ads', 'PAID', 'AGENCY_CARD',
         NULL, NULL);

END $$;
