package com.frilanceos.backend.finance.dto;

import com.frilanceos.backend.finance.PaymentStatus;
import jakarta.validation.constraints.NotNull;

/**
 * The drawer's status stepper, kept separate from a full edit the way a post's
 * status is — marking an invoice paid is the most frequent write in this
 * module and must not require resending every other field.
 *
 * <p>Only the two stored states are settable. «Прострочено» is not a state
 * anybody chooses; see {@link PaymentStatus}.
 */
public record UpdatePaymentStatusRequest(
        @NotNull PaymentStatus paymentStatus
) {
}
