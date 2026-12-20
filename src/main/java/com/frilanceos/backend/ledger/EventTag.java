package com.frilanceos.backend.ledger;

/** Matches the ledger-tag chip colors in DESIGN_SYSTEM.md section 6 (Ledger Line motif). */
public enum EventTag {
    MONEY,
    CONTENT,
    CLIENT,
    /** Added by hand from «+» → «Подія»: a Zoom call, a shoot, a meeting. */
    EVENT
}