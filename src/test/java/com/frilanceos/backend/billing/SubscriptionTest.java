package com.frilanceos.backend.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class SubscriptionTest {

    private static final Instant NOW = Instant.parse("2027-01-10T10:00:00Z");
    private static final Duration TWO_WEEKS = Duration.ofDays(14);

    @Test
    void aRunningTrialIsExtendedFromItsEnd() {
        Subscription s = new Subscription(UUID.randomUUID(), Plan.FREELANCER, NOW.plus(Duration.ofDays(5)));
        assertThat(s.statusAt(NOW)).isEqualTo(SubscriptionStatus.TRIAL);

        s.grantReviewBonus(TWO_WEEKS, NOW);

        assertThat(s.getTrialEndsAt()).isEqualTo(NOW.plus(Duration.ofDays(19)));
        assertThat(s.reviewBonusAvailable()).isFalse();
    }

    @Test
    void anEndedTrialGetsTheFullBonusFromNow() {
        Subscription s = new Subscription(UUID.randomUUID(), Plan.AGENCY, NOW.minus(Duration.ofDays(3)));
        assertThat(s.statusAt(NOW)).isEqualTo(SubscriptionStatus.EXPIRED);

        s.grantReviewBonus(TWO_WEEKS, NOW);

        assertThat(s.getTrialEndsAt()).isEqualTo(NOW.plus(TWO_WEEKS));
        assertThat(s.statusAt(NOW)).isEqualTo(SubscriptionStatus.TRIAL);
    }

    @Test
    void aPaidPeriodPastTheTrialIsWhatGetsExtended() {
        Subscription s = new Subscription(UUID.randomUUID(), Plan.AGENCY, NOW.minus(Duration.ofDays(20)));
        ReflectionTestUtils.setField(s, "paidUntil", NOW.plus(Duration.ofDays(10)));
        assertThat(s.statusAt(NOW)).isEqualTo(SubscriptionStatus.ACTIVE);

        s.grantReviewBonus(TWO_WEEKS, NOW);

        assertThat(s.getPaidUntil()).isEqualTo(NOW.plus(Duration.ofDays(24)));
        assertThat(s.accessUntil()).isEqualTo(NOW.plus(Duration.ofDays(24)));
    }
}
