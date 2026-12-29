package com.frilanceos.backend.dashboard.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One aggregated payload for the whole Overview screen — see dashboard.html
 * sections.
 *
 * <p>Every panel here is gated on the section it draws from
 * (DashboardService#getOverview), so a member without a grant gets an absent
 * panel rather than a 403 for the whole screen. "Absent" is null for
 * {@code revenue} and an empty list for the collections — deliberately not a
 * zeroed-out Revenue, which would render as a real ₴0 and read as fact.
 */
public record DashboardOverviewResponse(
        String dateLabel,
        String greeting,
        /** Null for everyone but the agency owner — it is the agency's income. */
        Revenue revenue,
        /** Empty without the Clients grant. */
        List<AttentionItemDto> attentionItems,
        /** Empty without the Content grant. */
        List<ContentPlanDayDto> contentPlanWeek,
        FinanceSummary financeSummary,
        /** Empty unless the caller is the owner or a project manager. */
        List<TeamMemberDto> teamWorkload,
        List<LedgerEntryDto> eventLedger,
        /**
         * «На сьогодні»: what is overdue, due today and due tomorrow, from the
         * sections the caller can see and only for their own clients.
         */
        List<TodayItemDto> today
) {

    /**
     * {@code kind}: PUBLICATION, APPROVAL, TARGET_TASK or PAYMENT.
     * {@code when}: OVERDUE, TODAY or TOMORROW. {@code detail} is the post
     * type, the target task kind or the payment amount; {@code platforms} is
     * only set for publications.
     */
    public record TodayItemDto(
            String kind,
            String when,
            LocalDate date,
            String title,
            String clientId,
            String clientName,
            String detail,
            BigDecimal amount,
            String currency,
            List<String> platforms,
            /** Events added by hand: when it starts, `HH:mm` in Kyiv time. Null for everything else. */
            String time,
            /** Events added by hand: where to join (Zoom, Meet), for everyone who sees the event. */
            String meetingUrl
    ) {
        public TodayItemDto(String kind, String when, LocalDate date, String title, String clientId,
                            String clientName, String detail, BigDecimal amount, String currency,
                            List<String> platforms) {
            this(kind, when, date, title, clientId, clientName, detail, amount, currency, platforms, null, null);
        }
    }

    public record Revenue(
            BigDecimal amount,
            String currency,
            double deltaPercent,
            List<RevenuePoint> series
    ) {
    }

    public record RevenuePoint(LocalDate date, BigDecimal cumulativeAmount) {
    }

    public record AttentionItemDto(
            String severity,
            String title,
            String subtitle,
            String metaLabel,
            boolean metaIsDanger
    ) {
    }

    public record ContentPlanDayDto(
            String dayLabel,
            LocalDate date,
            String clientLabel,
            String status
    ) {
    }

    /**
     * {@code scope} says whose money the rows are: {@code AGENCY} for the
     * owner's picture of the business, {@code PERSONAL} for a team member's own
     * pay. A member never receives {@code AGENCY}. Empty {@code rows} with
     * {@code PERSONAL} means no payouts this month.
     */
    public record FinanceSummary(
            String scope,
            List<FinanceRowDto> rows,
            /** AGENCY only: whether «Ціль на місяць» is set; without it the bars have nothing to fill. */
            boolean goalSet
    ) {
        public FinanceSummary(String scope, List<FinanceRowDto> rows) {
            this(scope, rows, false);
        }
    }

    public record FinanceRowDto(
            String label,
            BigDecimal amount,
            int percentOfGoal,
            String colorRole,
            /** What the bar is measured against (the goal, or the income for a share); null when nothing. */
            BigDecimal target
    ) {
        public FinanceRowDto(String label, BigDecimal amount, int percentOfGoal, String colorRole) {
            this(label, amount, percentOfGoal, colorRole, null);
        }
    }

    public record TeamMemberDto(
            String name,
            String role,
            int loadPercent,
            int clientCount,
            /** Null: no norm set, so there is nothing to measure the load against. */
            Integer clientNorm
    ) {
    }

    /**
     * {@code amount} is null and {@code direction} is "NONE" both for an entry
     * that never had a monetary value and for a member without the Finance
     * grant — indistinguishable on purpose.
     */
    public record LedgerEntryDto(
            String time,
            String actorInitials,
            String actorName,
            String description,
            String tag,
            BigDecimal amount,
            String direction,
            /** The day it happened (or, for an event added by hand, will happen), in Kyiv. */
            LocalDate date,
            /** For an event added by hand: ZOOM, SHOOT, MEETING or OTHER. Null otherwise. */
            String kind,
            /** For an event added by hand, so it can be deleted. Null otherwise. */
            String id,
            boolean canDelete,
            /** For an event added by hand: shown in the client's cabinet, and where to join. */
            boolean showToClient,
            String meetingUrl
    ) {
    }
}