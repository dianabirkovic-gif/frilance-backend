package com.frilanceos.backend.clients.dto;

import com.frilanceos.backend.clients.PaymentTerms;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

public record UpdateClientPackageRequest(
        boolean smm,
        boolean shoot,
        boolean target,
        @PositiveOrZero Integer postsPerMonth,
        @PositiveOrZero Integer storiesPerMonth,
        @PositiveOrZero Integer reelsPerMonth,
        @NotNull PaymentTerms paymentTerms,
        @Min(1) @Max(31) int cycleStartDay,
        @PositiveOrZero BigDecimal monthlyAmount
) {
}
