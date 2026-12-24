-- «Ціль на місяць» (Diana, Dec 24): the income goal and the share of income set aside for tax. A goal
-- holds from its month on, until the owner sets a new one.
ALTER TABLE monthly_goal ADD COLUMN tax_percent NUMERIC(5, 2);
