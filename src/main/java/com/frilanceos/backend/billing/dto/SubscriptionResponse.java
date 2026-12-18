package com.frilanceos.backend.billing.dto;

import com.frilanceos.backend.billing.Plan;
import com.frilanceos.backend.billing.SubscriptionStatus;
import java.time.Instant;

/**
 * What the app shows about the plan: price, whether the account is in its
 * trial, until when it may use the app and how many whole days that leaves,
 * and whether a review would still earn the bonus.
 */
public record SubscriptionResponse(Plan plan, int priceUah, SubscriptionStatus status, Instant trialEndsAt,
                                   Instant paidUntil, Instant accessUntil, long daysLeft,
                                   boolean reviewBonusAvailable, int reviewBonusDays) {
}
