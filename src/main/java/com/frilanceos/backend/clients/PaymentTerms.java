package com.frilanceos.backend.clients;

/** How a client pays for a month of work. */
public enum PaymentTerms {
    /** All of it at the start of the month. */
    ADVANCE,
    /** Half at the start, half at the end. */
    SPLIT,
    /** All of it after the month's report. */
    POSTPAID
}
