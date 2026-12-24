package com.frilanceos.backend.dashboard;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The order of the blocks on «Огляд», set once by each person and kept for them on every device
 * (Diana, Dec 24). Only the order is kept here: which blocks a person sees is still decided by
 * their role and access, so a key for a block they may not see changes nothing.
 */
@RestController
@Validated
public class DashboardOrderController {

    static final Set<String> BLOCKS = Set.of("today", "revenue", "attention", "content", "finance", "team", "events");

    /** {@code order}: block keys top to bottom; an empty list means the default order. */
    public record DashboardOrder(@NotNull @Size(max = 20) List<String> order) {
    }

    private final UserAccountRepository userAccountRepository;

    public DashboardOrderController(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    @GetMapping("/api/v1/me/dashboard-order")
    @Transactional(readOnly = true)
    public DashboardOrder get(@AuthenticationPrincipal SecurityUser currentUser) {
        String saved = accountOf(currentUser).getDashboardOrder();
        return new DashboardOrder(saved == null || saved.isBlank() ? List.of() : List.of(saved.split(",")));
    }

    @PutMapping("/api/v1/me/dashboard-order")
    @Transactional
    public DashboardOrder save(@AuthenticationPrincipal SecurityUser currentUser,
                               @RequestBody @jakarta.validation.Valid DashboardOrder request) {
        Set<String> keys = new LinkedHashSet<>();
        for (String key : request.order()) {
            if (!BLOCKS.contains(key)) {
                throw ApiException.badRequest("Unknown block");
            }
            keys.add(key);
        }
        accountOf(currentUser).setDashboardOrder(keys.isEmpty() ? null : String.join(",", keys));
        return new DashboardOrder(List.copyOf(keys));
    }

    private UserAccount accountOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }
}
