package com.frilanceos.backend.finance;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Every finder filters by {@code ownerId} — the tenant rule in this repo's
 * CLAUDE.md.
 *
 * <p>Unlike the clients and content-plan repositories there is no second,
 * per-member scoping layer here: a member holding the Finance grant sees the
 * agency's whole financial picture, the same rule the dashboard's revenue hero
 * and finance strip already follow. That is a decision, not an oversight — see
 * {@code ../freelance-all/new-requirements.md} #26 before narrowing it.
 */
public interface FinanceEntryRepository extends JpaRepository<FinanceEntry, UUID> {

    List<FinanceEntry> findByOwnerIdAndEntryDateBetween(UUID ownerId, LocalDate from, LocalDate to);

    List<FinanceEntry> findByOwnerIdAndClientIdAndEntryDateBetween(UUID ownerId, UUID clientId,
                                                                    LocalDate from, LocalDate to);

    /**
     * The unpaid operations whose deadline has passed. The register carries
     * these into every month until they are settled — an overdue receivable
     * that disappears because the month rolled over is one nobody chases.
     */
    List<FinanceEntry> findByOwnerIdAndPaymentStatusAndDueDateBefore(UUID ownerId, PaymentStatus paymentStatus,
                                                                      LocalDate date);

    /**
     * One member's own payouts for a window — the whole of «Моя зп». Filters on
     * the recipient *and* the tenant: the recipient id alone would be enough
     * today, but every finder in this repo carries {@code ownerId}.
     */
    List<FinanceEntry> findByOwnerIdAndRecipientUserIdAndTypeAndEntryDateBetween(
            UUID ownerId, UUID recipientUserId, FinanceEntryType type, LocalDate from, LocalDate to);

    /** One client's invoices — the client cabinet's «Оплата» tab. */
    List<FinanceEntry> findByOwnerIdAndClientIdAndType(UUID ownerId, UUID clientId, FinanceEntryType type);

    /**
     * Unpaid entries due on any of these days, across every tenant — the
     * morning reminder job picks the days, so one query serves them all.
     */
    List<FinanceEntry> findByTypeAndPaymentStatusAndDueDateIn(FinanceEntryType type, PaymentStatus paymentStatus,
                                                              Collection<LocalDate> dueDates);
}
