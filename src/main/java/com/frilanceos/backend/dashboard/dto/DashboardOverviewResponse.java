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
        /** Null without the Finance grant. */
        Revenue revenue,
        /** Empty without the Clients grant. */
        List<AttentionItemDto> attentionItems,
        /** Empty without the Content grant. */
        List<ContentPlanDayDto> contentPlanWeek,
        FinanceSummary financeSummary,
        /** Empty for non-owners — the roster is owner-only. */
        List<TeamMemberDto> teamWorkload,
        List<LedgerEntryDto> eventLedger
) {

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

    /** Empty {@code rows} when the member has no Finance grant (RBAC, FR-03/FR-09). */
    public record FinanceSummary(
            List<FinanceRowDto> rows
    ) {
    }

    public record FinanceRowDto(
            String label,
            BigDecimal amount,
            int percentOfGoal,
            String colorRole
    ) {
    }

    public record TeamMemberDto(
            String name,
            String role,
            int loadPercent,
            int clientCount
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
            String direction
    ) {
    }
}