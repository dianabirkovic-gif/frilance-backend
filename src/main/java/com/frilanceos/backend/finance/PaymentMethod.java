package com.frilanceos.backend.finance;

/**
 * FR-09. «Спосіб оплати» — how the money moved, as the register's mockup
 * labels it (Карта / Переказ / Рахунок / Картка агентства).
 *
 * <p>Descriptive only: nothing in this module behaves differently per method,
 * and no payment provider is integrated. It is here because a ledger row that
 * cannot say how it was paid is one the owner has to remember for.
 */
public enum PaymentMethod {
    /** Карта — a client's card payment. */
    CARD,
    /** Переказ — bank transfer, how team payouts go out. */
    BANK_TRANSFER,
    /** Рахунок — billed by invoice. */
    INVOICE,
    /** Картка агентства — the agency's own card, e.g. an ad budget. */
    AGENCY_CARD,
    /** Готівка. */
    CASH
}
