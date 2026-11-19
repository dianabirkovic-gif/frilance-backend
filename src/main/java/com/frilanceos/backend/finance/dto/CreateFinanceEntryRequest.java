package com.frilanceos.backend.finance.dto;

import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.finance.PaymentMethod;
import com.frilanceos.backend.finance.PaymentStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * FR-09's "додати операцію": what it was, how much, when, and — for an invoice
 * — who owes it and by when.
 *
 * <p>The amount is always positive; direction comes from {@code type}, not from
 * the sign, so there is one representation of "₴3 400 out" rather than two.
 */
public record CreateFinanceEntryRequest(
        @NotNull FinanceEntryType type,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
        @NotNull LocalDate entryDate,
        @NotBlank @Size(max = 255) String title,
        @Size(max = 500) String description,
        /** Optional: a tax reserve or a team payout is about no client. */
        UUID clientId,
        @Size(max = 255) String counterparty,
        /** Optional — a new operation is PAID unless the caller says it is still awaited. */
        PaymentStatus paymentStatus,
        @NotNull PaymentMethod paymentMethod,
        /** «Термін оплати». Null means nothing is owed, so the row can never read as overdue. */
        LocalDate dueDate,
        @Size(max = 32) String invoiceNumber,
        /**
         * Only for a PAYOUT: the team member being paid. The member then sees
         * this row under «Моя зп». Optional — a payout to someone without a
         * login keeps a free-text {@code counterparty}.
         */
        UUID recipientUserId
) {
}
