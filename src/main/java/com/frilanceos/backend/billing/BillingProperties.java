package com.frilanceos.backend.billing;

import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app.billing.*}: monthly prices in hryvnias, trial length and the
 * review bonus, all in days. Changing a price here changes what the app shows;
 * the terms of use state the same numbers and must be updated with it.
 *
 * <p>{@code freeAccountEmails}: owners whose account is free for good, such as
 * the site's own owner. Their whole team is covered with them. Set on the
 * server only, so nobody can grant it from inside the app.
 */
@ConfigurationProperties(prefix = "app.billing")
public record BillingProperties(int freelancerPriceUah, int agencyPriceUah, int trialDays, int reviewBonusDays,
                                List<String> freeAccountEmails) {

    public BillingProperties {
        freeAccountEmails = freeAccountEmails == null ? List.of() : freeAccountEmails.stream()
                .map(String::strip)
                .filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT))
                .toList();
    }

    public boolean isFreeAccount(String email) {
        return email != null && freeAccountEmails.contains(email.strip().toLowerCase(Locale.ROOT));
    }

    public int priceFor(Plan plan) {
        return plan == Plan.AGENCY ? agencyPriceUah : freelancerPriceUah;
    }
}
