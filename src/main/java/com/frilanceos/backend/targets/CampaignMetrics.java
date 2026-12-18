package com.frilanceos.backend.targets;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

/**
 * The sums and the ratios derived from them. Ratios are computed from the
 * <em>sums</em>, never averaged from daily ratios — an average of daily CTRs
 * weights a quiet day like a busy one and gives a different (wrong) number.
 *
 * <p>A ratio whose denominator is zero is {@code null} ("no figure", rendered as
 * a dash), never 0 — a CPL of 0 would read as the best result there is.
 *
 * <p>{@code reach} is the sum of the days' reach. The same person reached on two
 * days counts twice, so over a period it is an upper bound on unique reach, not
 * the unique figure; the UI says so.
 */
public record CampaignMetrics(
        BigDecimal spend,
        long impressions,
        long reach,
        long clicks,
        long leads,
        BigDecimal revenue,
        /** Clicks per 100 impressions, %. */
        BigDecimal ctr,
        /** Spend per click. */
        BigDecimal cpc,
        /** Spend per lead. */
        BigDecimal cpl,
        /** Spend per 1000 impressions. */
        BigDecimal cpm,
        /** Revenue per unit of spend; only when there is revenue and spend. */
        BigDecimal roas,
        /** Sales the client reported for the period. */
        long sales,
        /** Spend per sale. */
        BigDecimal costPerSale,
        /** Sales per 100 leads, %: how many leads became buyers. */
        BigDecimal leadToSale,
        /** Revenue minus spend; only when there is revenue — without it «no payback» would be a guess. */
        BigDecimal profit
) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    public static CampaignMetrics of(Collection<TargetCampaignStat> stats) {
        return of(stats, java.util.List.of());
    }

    /**
     * Daily ad numbers plus the period results (sales and revenue the client
     * reported). Revenue is the sum of both: a daily row may carry a purchase value
     * imported from the ad cabinet, a result row what the client actually sold.
     */
    public static CampaignMetrics of(Collection<TargetCampaignStat> stats,
                                     Collection<TargetCampaignResult> results) {
        long sales = 0;
        BigDecimal resultRevenue = BigDecimal.ZERO;
        for (TargetCampaignResult result : results) {
            sales += result.getSales();
            resultRevenue = resultRevenue.add(result.getRevenue());
        }
        CampaignMetrics ads = ofStats(stats);
        return of(ads.spend(), ads.impressions(), ads.reach(), ads.clicks(), ads.leads(),
                ads.revenue().add(resultRevenue), sales);
    }

    private static CampaignMetrics ofStats(Collection<TargetCampaignStat> stats) {
        BigDecimal spend = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        long impressions = 0;
        long reach = 0;
        long clicks = 0;
        long leads = 0;
        for (TargetCampaignStat stat : stats) {
            spend = spend.add(stat.getSpend());
            revenue = revenue.add(stat.getRevenue());
            impressions += stat.getImpressions();
            reach += stat.getReach();
            clicks += stat.getClicks();
            leads += stat.getLeads();
        }
        return of(spend, impressions, reach, clicks, leads, revenue, 0);
    }

    public static CampaignMetrics of(BigDecimal spend, long impressions, long reach, long clicks, long leads,
                                     BigDecimal revenue) {
        return of(spend, impressions, reach, clicks, leads, revenue, 0);
    }

    public static CampaignMetrics of(BigDecimal spend, long impressions, long reach, long clicks, long leads,
                                     BigDecimal revenue, long sales) {
        return new CampaignMetrics(
                spend, impressions, reach, clicks, leads, revenue,
                impressions > 0 ? ratio(BigDecimal.valueOf(clicks).multiply(HUNDRED), impressions) : null,
                clicks > 0 ? ratio(spend, clicks) : null,
                leads > 0 ? ratio(spend, leads) : null,
                impressions > 0 ? ratio(spend.multiply(THOUSAND), impressions) : null,
                revenue.signum() > 0 && spend.signum() > 0
                        ? revenue.divide(spend, 2, RoundingMode.HALF_UP) : null,
                sales,
                sales > 0 ? ratio(spend, sales) : null,
                leads > 0 && sales > 0 ? ratio(BigDecimal.valueOf(sales).multiply(HUNDRED), leads) : null,
                revenue.signum() > 0 ? revenue.subtract(spend) : null);
    }

    private static BigDecimal ratio(BigDecimal numerator, long denominator) {
        return numerator.divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }
}
