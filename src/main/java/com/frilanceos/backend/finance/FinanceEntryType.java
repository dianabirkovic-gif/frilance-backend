package com.frilanceos.backend.finance;

/**
 * FR-09. What kind of operation a register row is. Also decides its direction:
 * the register's mockup distinguishes money in from money out by the arrow in
 * the row's icon, not by separate tables or separate tabs.
 */
public enum FinanceEntryType {
    /** Money in — a client invoice. */
    INCOME,
    /** Money out that is not a person: ad budgets, tools, subscriptions. */
    EXPENSE,
    /** Money out, set aside for tax. */
    TAX,
    /** Money out to a member of the team. */
    PAYOUT;

    public boolean isIncoming() {
        return this == INCOME;
    }
}
