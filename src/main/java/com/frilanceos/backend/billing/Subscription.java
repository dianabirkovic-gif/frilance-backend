package com.frilanceos.backend.billing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * One tenant's plan and how long it may use the app. Keyed by the tenant id
 * (the freelancer's or agency owner's user id), so it is shared by the whole
 * agency rather than scoped inside it.
 */
@Entity
@Table(name = "subscription")
public class Subscription {

    @Id
    @Column(name = "owner_id")
    private UUID ownerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Plan plan;

    @Column(name = "trial_ends_at", nullable = false)
    private Instant trialEndsAt;

    @Column(name = "paid_until")
    private Instant paidUntil;

    @Column(name = "review_bonus_granted_at")
    private Instant reviewBonusGrantedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Subscription() {
    }

    public Subscription(UUID ownerId, Plan plan, Instant trialEndsAt) {
        this.ownerId = ownerId;
        this.plan = plan;
        this.trialEndsAt = trialEndsAt;
        this.createdAt = Instant.now();
    }

    /** The later of the trial's end and the paid period's end. */
    public Instant accessUntil() {
        return paidUntil != null && paidUntil.isAfter(trialEndsAt) ? paidUntil : trialEndsAt;
    }

    public SubscriptionStatus statusAt(Instant now) {
        if (paidUntil != null && paidUntil.isAfter(now)) {
            return SubscriptionStatus.ACTIVE;
        }
        return trialEndsAt.isAfter(now) ? SubscriptionStatus.TRIAL : SubscriptionStatus.EXPIRED;
    }

    public boolean reviewBonusAvailable() {
        return reviewBonusGrantedAt == null;
    }

    /**
     * Adds {@code bonus} to whatever currently covers the account: the paid
     * period if there is one running past the trial, otherwise the trial —
     * counted from now if the trial has already ended, so a late review still
     * earns the full bonus.
     */
    public void grantReviewBonus(Duration bonus, Instant now) {
        if (paidUntil != null && paidUntil.isAfter(trialEndsAt) && paidUntil.isAfter(now)) {
            paidUntil = paidUntil.plus(bonus);
        } else {
            Instant from = trialEndsAt.isAfter(now) ? trialEndsAt : now;
            trialEndsAt = from.plus(bonus);
        }
        reviewBonusGrantedAt = now;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public Plan getPlan() {
        return plan;
    }

    public Instant getTrialEndsAt() {
        return trialEndsAt;
    }

    public Instant getPaidUntil() {
        return paidUntil;
    }
}
