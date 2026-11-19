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
 * A full replacement of one register row — PUT semantics, so a field the
 * caller omits is a field cleared. {@code paymentStatus} is required here,
 * unlike on create: an edit that forgot it would silently mark a pending
 * invoice paid.
 */
public record UpdateFinanceEntryRequest(
        @NotNull FinanceEntryType type,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
        @NotNull LocalDate entryDate,
        @NotBlank @Size(max = 255) String title,
        @Size(max = 500) String description,
        UUID clientId,
        @Size(max = 255) String counterparty,
        @NotNull PaymentStatus paymentStatus,
        @NotNull PaymentMethod paymentMethod,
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
