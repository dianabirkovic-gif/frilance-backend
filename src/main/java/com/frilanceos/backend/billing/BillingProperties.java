package com.frilanceos.backend.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.billing.*}: monthly prices in hryvnias, trial length and the
 * review bonus, all in days. Changing a price here changes what the app shows;
 * the terms of use state the same numbers and must be updated with it.
 */
@ConfigurationProperties(prefix = "app.billing")
public record BillingProperties(int freelancerPriceUah, int agencyPriceUah, int trialDays, int reviewBonusDays) {

    public int priceFor(Plan plan) {
        return plan == Plan.AGENCY ? agencyPriceUah : freelancerPriceUah;
    }
}
