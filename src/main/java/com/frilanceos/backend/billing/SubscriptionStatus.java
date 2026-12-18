package com.frilanceos.backend.billing;

/** Derived on every read from the subscription's dates, never stored. */
public enum SubscriptionStatus {
    /** Inside the free trial (including any review bonus). */
    TRIAL,
    /** Paid for the current period. */
    ACTIVE,
    /** Neither trial nor a paid period covers today. */
    EXPIRED
}
