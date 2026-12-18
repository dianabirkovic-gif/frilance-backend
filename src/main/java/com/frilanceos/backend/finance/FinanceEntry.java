package com.frilanceos.backend.finance;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * FR-09. One operation in the agency's register: an invoice, an expense, a
 * team payout or a tax reserve, all in the one table — DESIGN_SYSTEM.md 12.7's
 * "поєднує доходи й витрати в одному реєстрі", which is also how the owner
 * reads the net movement of money in a month.
 *
 * <p>{@code clientName} is denormalized from {@code Client.name} the same way
 * {@code Post} does it, so the register renders without joining the clients
 * module; {@link FinanceService} refreshes it on every write. It outlives the
 * client row itself (V15 sets {@code client_id} null on delete rather than
 * cascading) — deleting a client must not erase the money that moved.
 *
 * <p>Currency conversion is still out of scope: every amount is in the tenant's
 * own currency and {@code currency} records which that was.
 */
@Entity
@Table(name = "finance_entry")
public class FinanceEntry extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FinanceEntryType type;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String currency;

    /** «Дата виставлення» — when the operation was issued or incurred. */
    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(nullable = false)
    private String title;

    @Column
    private String description;

    /** Null for operations that are about no client — a tax reserve, a payout. */
    @Column(name = "client_id")
    private UUID clientId;

    @Column(name = "client_name")
    private String clientName;

    /** «Отримувач» when there is no client row behind it: 'Оксана (SMM)', 'Meta Ads'. */
    @Column
    private String counterparty;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    private PaymentStatus paymentStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false)
    private PaymentMethod paymentMethod;

    /** «Термін оплати». Null when nothing is owed — which is also what keeps a row from ever reading as overdue. */
    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "invoice_number")
    private String invoiceNumber;

    /**
     * The team member's account a PAYOUT is paid to, when it is paid to one.
     * It is what «Моя зп» matches on, so a member sees their own pay and
     * nobody else's. Null for every non-payout and for a payout to someone
     * without a login (counterparty stays free text then).
     */
    @Column(name = "recipient_user_id")
    private UUID recipientUserId;

    /** When the team last e-mailed the client a reminder about this invoice. */
    @Column(name = "client_reminded_at")
    private Instant clientRemindedAt;

    protected FinanceEntry() {
    }

    public FinanceEntry(UUID ownerId, FinanceEntryType type, BigDecimal amount, String currency,
                         LocalDate entryDate, String title, String description, UUID clientId, String clientName,
                         String counterparty, PaymentStatus paymentStatus, PaymentMethod paymentMethod,
                         LocalDate dueDate, String invoiceNumber) {
        this(ownerId, type, amount, currency, entryDate, title, description, clientId, clientName, counterparty,
                paymentStatus, paymentMethod, dueDate, invoiceNumber, null);
    }

    public FinanceEntry(UUID ownerId, FinanceEntryType type, BigDecimal amount, String currency,
                         LocalDate entryDate, String title, String description, UUID clientId, String clientName,
                         String counterparty, PaymentStatus paymentStatus, PaymentMethod paymentMethod,
                         LocalDate dueDate, String invoiceNumber, UUID recipientUserId) {
        super(ownerId);
        this.type = type;
        this.amount = amount;
        this.currency = currency;
        this.entryDate = entryDate;
        this.title = title;
        this.description = description;
        this.clientId = clientId;
        this.clientName = clientName;
        this.counterparty = counterparty;
        this.paymentStatus = paymentStatus;
        this.paymentMethod = paymentMethod;
        this.dueDate = dueDate;
        this.invoiceNumber = invoiceNumber;
        this.recipientUserId = recipientUserId;
    }

    public FinanceEntryType getType() {
        return type;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public LocalDate getEntryDate() {
        return entryDate;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getClientName() {
        return clientName;
    }

    public String getCounterparty() {
        return counterparty;
    }

    public PaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    public PaymentMethod getPaymentMethod() {
        return paymentMethod;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    public UUID getRecipientUserId() {
        return recipientUserId;
    }

    /**
     * Money that actually moved. The stat cards and the cash-flow chart count
     * only these: an invoice that has been sent is not income until it is
     * paid, which is why the mockup's own «Дохід» excludes the ₴41 000 sitting
     * unpaid in its table.
     */
    public boolean isSettled() {
        return paymentStatus == PaymentStatus.PAID;
    }

    /**
     * «Прострочено» — the third status the register shows and the one nothing
     * stores. An entry is overdue when it is still awaiting payment and its
     * deadline has passed; a row with no deadline never is.
     */
    public boolean isOverdue(LocalDate today) {
        return paymentStatus == PaymentStatus.PENDING && dueDate != null && dueDate.isBefore(today);
    }

    public void update(FinanceEntryType type, BigDecimal amount, LocalDate entryDate, String title,
                        String description, UUID clientId, String clientName, String counterparty,
                        PaymentStatus paymentStatus, PaymentMethod paymentMethod, LocalDate dueDate,
                        String invoiceNumber, UUID recipientUserId) {
        this.type = type;
        this.amount = amount;
        this.entryDate = entryDate;
        this.title = title;
        this.description = description;
        this.clientId = clientId;
        this.clientName = clientName;
        this.counterparty = counterparty;
        this.paymentStatus = paymentStatus;
        this.paymentMethod = paymentMethod;
        this.dueDate = dueDate;
        this.invoiceNumber = invoiceNumber;
        this.recipientUserId = recipientUserId;
    }

    public Instant getClientRemindedAt() {
        return clientRemindedAt;
    }

    public void markClientReminded(Instant at) {
        this.clientRemindedAt = at;
    }

    /** The drawer's status stepper, kept separate from a full edit — same shape as a post's status. */
    public void updatePaymentStatus(PaymentStatus paymentStatus) {
        this.paymentStatus = paymentStatus;
    }
}
