package com.frilanceos.backend.finance.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTOs behind the Фінанси screen (FR-09) — one aggregated shape per endpoint. */
public final class FinanceResponse {

    private FinanceResponse() {
    }

    /**
     * One month of the register: the four stat cards, the cash-flow chart, the
     * operations table and the screen's own client picker, in a single payload
     * — the same "one screen, one call" shape the content plan uses.
     *
     * <p>{@code month} is {@code YYYY-MM}; the label above it is formatted
     * client-side so it follows the user's chosen locale.
     */
    public record FinanceDto(
            String month,
            /** The tenant's currency — every amount here is in it, unconverted. */
            String currency,
            String selectedClientId,
            /** The chips' filter, echoed back; null means «Усі операції». */
            String selectedType,
            List<FinanceClientDto> clients,
            /** Active team members a payout can be addressed to — the create form's recipient picker. */
            List<FinanceMemberDto> members,
            FinanceSummaryDto summary,
            List<FinanceFlowPointDto> flow,
            List<FinanceEntryDto> entries
    ) {
    }

    /**
     * The four stat cards. The first three are a sum with a month-on-month
     * delta; the fourth is progress toward a goal instead, because a tax
     * reserve is a target to fill rather than a number that grows on its own
     * (DESIGN_SYSTEM.md 12.7 — deliberately not unified with the other three).
     *
     * <p>Every total counts <em>settled</em> money only: an invoice that has
     * been sent is not income until it is paid. Deltas are null rather than
     * zero when the previous month has nothing to compare against — a "+100%"
     * off an empty month is an invention.
     */
    public record FinanceSummaryDto(
            BigDecimal income,
            Integer incomeDeltaPercent,
            BigDecimal expenses,
            Integer expensesDeltaPercent,
            BigDecimal netProfit,
            Integer netProfitDeltaPercent,
            BigDecimal taxReserve,
            /** From {@code monthly_goal}; zero when the month has no goal set. */
            BigDecimal taxReserveGoal,
            int taxReservePercentOfGoal,
            /** How much is owed to the agency right now — unpaid invoices past their deadline. */
            BigDecimal overdueReceivable,
            int overdueCount
    ) {
    }

    /**
     * One day of the Ledger Line, cumulative from the 1st — the dual-series
     * cash-flow chart of DESIGN_SYSTEM.md 12.7 (income solid, expenses
     * dashed). The series stops at today for the current month rather than
     * running a flat line to the 31st.
     */
    public record FinanceFlowPointDto(
            LocalDate date,
            BigDecimal cumulativeIncome,
            BigDecimal cumulativeExpense
    ) {
    }

    /** One row of the register, and everything its detail drawer shows. */
    public record FinanceEntryDto(
            String id,
            String type,
            /** {@code IN} or {@code OUT} — the row's arrow icon, derived from {@code type}. */
            String direction,
            String title,
            String description,
            BigDecimal amount,
            String currency,
            String clientId,
            String clientName,
            /** «Отримувач» when no client is behind it: 'Оксана (SMM)', 'Meta Ads'. */
            String counterparty,
            LocalDate entryDate,
            LocalDate dueDate,
            /** The stored state: {@code PENDING} or {@code PAID}. */
            String paymentStatus,
            /**
             * Awaiting payment past its deadline. Derived, never stored — the
             * register's third status («Прострочено») is a fact about today,
             * not a field somebody set.
             */
            boolean overdue,
            String paymentMethod,
            String invoiceNumber,
            /**
             * This row is dated outside the month being viewed: an unpaid
             * overdue operation, carried forward so it stays visible until it
             * is settled. The table says so rather than showing a stray date.
             */
            boolean carriedOver,
            /** The team member a payout is paid to, when it is paid to one. */
            String recipientUserId,
            /** When the team last e-mailed the client about this invoice, or null. */
            java.time.Instant clientRemindedAt
    ) {
    }

    /** One row of the recipient picker. */
    public record FinanceMemberDto(
            String id,
            String name
    ) {
    }

    /**
     * «Моя зп»: one member's own pay for one month. Deliberately a different
     * shape from {@link FinanceEntryDto} — no client, invoice or counterparty
     * — so nothing about the agency's money can leak through it by being
     * added to the register's DTO later.
     */
    public record MySalaryDto(
            String month,
            String currency,
            /** Paid out this month. */
            BigDecimal paidTotal,
            /** Accrued but not yet paid. */
            BigDecimal pendingTotal,
            List<MySalaryPaymentDto> payments
    ) {
    }

    public record MySalaryPaymentDto(
            String id,
            String title,
            String description,
            BigDecimal amount,
            String currency,
            LocalDate entryDate,
            LocalDate dueDate,
            /** {@code PENDING} or {@code PAID}. */
            String paymentStatus,
            boolean overdue,
            String paymentMethod
    ) {
    }

    /**
     * One row of the screen's client picker — the «Клієнт» filter and the
     * create form's client field.
     *
     * <p>Served here rather than by {@code GET /api/v1/clients} for the reason
     * the content plan serves its own (#19): a member may hold Finance access
     * without Clients access, and that endpoint would correctly 403 them out
     * of a picker they need in order to file an invoice at all.
     */
    public record FinanceClientDto(
            String id,
            String name
    ) {
    }
}
