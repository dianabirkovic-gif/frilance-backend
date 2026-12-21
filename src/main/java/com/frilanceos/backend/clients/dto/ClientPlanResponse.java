package com.frilanceos.backend.clients.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** The client card's path, package and current month, in one read. */
public record ClientPlanResponse(String stage, PackageDto pkg, MonthDto month) {

    /**
     * What the agency does for the client each month. {@code paymentTerms} and
     * {@code monthlyAmount} are the owner's: null for anyone else.
     */
    public record PackageDto(boolean smm, boolean shoot, boolean target,
                             Integer postsPerMonth, Integer storiesPerMonth, Integer reelsPerMonth,
                             String paymentTerms, int cycleStartDay, BigDecimal monthlyAmount) {
    }

    /** The client's current month, {@code start}..{@code end} inclusive, and its checklist. */
    public record MonthDto(LocalDate start, LocalDate end, List<MonthItemDto> items) {
    }

    /**
     * One checklist item. {@code fromFinance}: done because «Фінанси» shows the payment, not by a
     * tick. {@code amount}: the payment it stands for, on payment items only.
     */
    public record MonthItemDto(String key, boolean done, boolean fromFinance, String doneBy,
                               BigDecimal amount, LocalDate due) {
    }
}
