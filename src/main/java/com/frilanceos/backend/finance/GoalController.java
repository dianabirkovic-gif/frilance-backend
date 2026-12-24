package com.frilanceos.backend.finance;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * «Ціль на місяць» (Diana, Dec 24): how much the agency means to earn in a month and what share of
 * income goes to the tax reserve. Set once, it holds for the following months until changed. Only
 * the account's owner sets or reads it.
 */
@RestController
public class GoalController {

    /** {@code since}: the month this goal was set for; null when there is none yet. */
    public record GoalDto(BigDecimal revenueGoal, BigDecimal taxPercent, String since) {
    }

    public record GoalRequest(@NotNull @DecimalMin("0") @DecimalMax("1000000000") BigDecimal revenueGoal,
                              @DecimalMin("0") @DecimalMax("100") BigDecimal taxPercent) {
    }

    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    private final MonthlyGoalRepository goalRepository;
    private final AccessService accessService;

    public GoalController(MonthlyGoalRepository goalRepository, AccessService accessService) {
        this.goalRepository = goalRepository;
        this.accessService = accessService;
    }

    @GetMapping("/api/v1/finance/goal")
    @Transactional(readOnly = true)
    public GoalDto get(@AuthenticationPrincipal SecurityUser currentUser) {
        UUID tenantId = requireOwner(currentUser);
        return goalRepository.findFirstByOwnerIdAndGoalMonthLessThanEqualOrderByGoalMonthDesc(tenantId,
                        YearMonth.now(KYIV).toString())
                .map(goal -> new GoalDto(goal.getRevenueGoal(), goal.getTaxPercent(), goal.getGoalMonth().toString()))
                .orElse(new GoalDto(null, null, null));
    }

    /** Applies from the current month on; earlier months keep the goal they had. */
    @PutMapping("/api/v1/finance/goal")
    @Transactional
    public GoalDto save(@AuthenticationPrincipal SecurityUser currentUser, @Valid @RequestBody GoalRequest request) {
        UUID tenantId = requireOwner(currentUser);
        YearMonth month = YearMonth.now(KYIV);
        MonthlyGoal goal = goalRepository.findByOwnerIdAndGoalMonth(tenantId, month.toString())
                .orElseGet(() -> new MonthlyGoal(tenantId, month, BigDecimal.ZERO, BigDecimal.ZERO));
        goal.set(request.revenueGoal(), request.taxPercent());
        goalRepository.save(goal);
        return new GoalDto(goal.getRevenueGoal(), goal.getTaxPercent(), month.toString());
    }

    private UUID requireOwner(SecurityUser currentUser) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the account's owner sets the goal");
        }
        accessService.requireView(currentUser, AppSection.FINANCE);
        return TenantContext.currentTenantId();
    }
}
