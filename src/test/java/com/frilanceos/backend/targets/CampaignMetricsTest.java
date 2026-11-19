package com.frilanceos.backend.targets;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CampaignMetricsTest {

    private static TargetCampaignStat day(String spend, long impressions, long reach, long clicks, long leads,
                                          String revenue) {
        return new TargetCampaignStat(UUID.randomUUID(), UUID.randomUUID(), LocalDate.now(), new BigDecimal(spend),
                impressions, reach, clicks, leads, new BigDecimal(revenue));
    }

    @Test
    void derivesTheRatiosFromTheSums() {
        CampaignMetrics m = CampaignMetrics.of(List.of(day("100.00", 10_000, 8_000, 200, 10, "400.00")));

        assertThat(m.ctr()).isEqualByComparingTo("2.00");   // 200 / 10000 * 100
        assertThat(m.cpc()).isEqualByComparingTo("0.50");   // 100 / 200
        assertThat(m.cpl()).isEqualByComparingTo("10.00");  // 100 / 10
        assertThat(m.cpm()).isEqualByComparingTo("10.00");  // 100 / 10000 * 1000
        assertThat(m.roas()).isEqualByComparingTo("4.00");  // 400 / 100
    }

    /**
     * A quiet day must not weigh like a busy one: the period's CTR is total clicks
     * over total impressions, not the mean of the days' CTRs (which would say 5.5%).
     */
    @Test
    void ratiosAreNotAveragedFromDailyRatios() {
        CampaignMetrics m = CampaignMetrics.of(List.of(
                day("10", 100, 100, 10, 1, "0"),         // 10% CTR on a quiet day
                day("90", 9_900, 9_000, 100, 9, "0")));  // ~1% CTR on a busy one

        assertThat(m.ctr()).isEqualByComparingTo("1.10"); // 110 / 10000
        assertThat(m.impressions()).isEqualTo(10_000);
    }

    /** "No figure", never 0: a CPL of 0 would read as the best result there is. */
    @Test
    void aRatioWithNothingToDivideByIsNull() {
        CampaignMetrics m = CampaignMetrics.of(List.of(day("50.00", 1_000, 900, 0, 0, "0")));

        assertThat(m.cpl()).isNull();
        assertThat(m.cpc()).isNull();
        assertThat(m.roas()).isNull();
        assertThat(m.ctr()).isEqualByComparingTo("0.00");
    }

    @Test
    void noStatsAtAllIsAllNullRatiosAndZeroSums() {
        CampaignMetrics m = CampaignMetrics.of(List.of());

        assertThat(m.spend()).isEqualByComparingTo("0");
        assertThat(m.ctr()).isNull();
        assertThat(m.cpm()).isNull();
    }
}
