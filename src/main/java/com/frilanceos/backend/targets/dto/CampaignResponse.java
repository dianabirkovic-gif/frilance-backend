package com.frilanceos.backend.targets.dto;

import com.frilanceos.backend.targets.dto.TargetResponse.TargetClientDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTOs behind the Кампанії tab and the analysis. */
public final class CampaignResponse {

    private CampaignResponse() {
    }

    /** The sums and the ratios derived from them; a ratio is null when its denominator is zero. */
    public record MetricsDto(
            BigDecimal spend,
            long impressions,
            long reach,
            long clicks,
            long leads,
            BigDecimal revenue,
            BigDecimal ctr,
            BigDecimal cpc,
            BigDecimal cpl,
            BigDecimal cpm,
            BigDecimal roas,
            long sales,
            BigDecimal costPerSale,
            /** Sales per 100 leads, %. */
            BigDecimal leadToSale,
            /** Revenue minus spend; null when no revenue is known. */
            BigDecimal profit
    ) {
    }

    public record CampaignDto(
            String id,
            String clientId,
            String clientName,
            String name,
            String platform,
            String status,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal budget,
            /** Over every day entered so far. */
            MetricsDto totals,
            /** Days with stats entered. */
            int statDays,
            String funnelKey,
            String funnelOutcome,
            String funnelNote,
            LocalDate funnelFrom,
            LocalDate funnelTo,
            /** The figures for funnelFrom..funnelTo only; null without that period. */
            MetricsDto funnelTotals,
            /** First and last day with stats, to suggest the funnel's period; null without stats. */
            LocalDate firstStatDate,
            LocalDate lastStatDate
    ) {
    }

    public record CampaignListDto(
            String selectedClientId,
            List<TargetClientDto> clients,
            List<CampaignDto> campaigns
    ) {
    }

    public record StatRowDto(String id, LocalDate date, MetricsDto metrics) {
    }

    /** Sales and revenue the client reported for one period. */
    public record ResultRowDto(String id, LocalDate periodFrom, LocalDate periodTo, long sales, BigDecimal revenue) {
    }

    /** What an import did: new days added, existing days replaced. */
    public record StatImportResultDto(int created, int updated) {
    }

    public record CampaignStatsDto(CampaignDto campaign, List<StatRowDto> rows, List<ResultRowDto> results) {
    }

    public record CampaignAnalyticsDto(
            String campaignId,
            String name,
            String clientName,
            String platform,
            MetricsDto metrics
    ) {
    }

    public record PlatformAnalyticsDto(String platform, MetricsDto metrics) {
    }

    public record DailyAnalyticsDto(LocalDate date, MetricsDto metrics) {
    }

    /** One period of stats for one client, or for every client the caller may see. */
    public record AnalyticsDto(
            String selectedClientId,
            LocalDate from,
            LocalDate to,
            List<TargetClientDto> clients,
            MetricsDto totals,
            List<CampaignAnalyticsDto> byCampaign,
            List<PlatformAnalyticsDto> byPlatform,
            List<DailyAnalyticsDto> daily
    ) {
    }
}
