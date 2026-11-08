package com.frilanceos.backend.finance;

/**
 * FR-09. The stored half of the register's payment taxonomy.
 *
 * <p>The mockup names three states — Очікує / Оплачено / Прострочено — but only
 * two of them are facts somebody enters. «Прострочено» is what PENDING becomes
 * when its due date passes, so it is derived on read
 * ({@link FinanceEntry#isOverdue}) rather than stored: a stored OVERDUE would
 * be wrong from the moment the deadline passed until whatever job flipped it
 * next ran, and nothing here runs jobs. See
 * {@code ../freelance-all/new-requirements.md} #26.
 */
public enum PaymentStatus {
    PENDING,
    PAID
}
