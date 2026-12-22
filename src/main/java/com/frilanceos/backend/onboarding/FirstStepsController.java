package com.frilanceos.backend.onboarding;

import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.portal.ClientPortalLinkRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * «Перші кроки»: what a new owner sets up first, each step ticked from what is already in the
 * account, so nothing has to be marked by hand. Only the account's owner sees it; it goes away
 * when they close it.
 */
@RestController
public class FirstStepsController {

    public record Step(String key, boolean done) {
    }

    /** {@code show}: the owner hasn't closed it. Steps in the order to do them. */
    public record FirstSteps(boolean show, List<Step> steps) {
    }

    private final UserAccountRepository userAccountRepository;
    private final ClientRepository clientRepository;
    private final PostRepository postRepository;
    private final ClientPortalLinkRepository portalLinkRepository;

    public FirstStepsController(UserAccountRepository userAccountRepository, ClientRepository clientRepository,
                                PostRepository postRepository, ClientPortalLinkRepository portalLinkRepository) {
        this.userAccountRepository = userAccountRepository;
        this.clientRepository = clientRepository;
        this.postRepository = postRepository;
        this.portalLinkRepository = portalLinkRepository;
    }

    @GetMapping("/api/v1/me/first-steps")
    @Transactional(readOnly = true)
    public FirstSteps get(@AuthenticationPrincipal SecurityUser currentUser) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            return new FirstSteps(false, List.of());
        }
        UserAccount owner = ownerOf(currentUser);
        var tenant = currentUser.getTenantId();
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("CLIENT", clientRepository.countByOwnerId(tenant) > 0));
        steps.add(new Step("POST", postRepository.countByOwnerId(tenant) > 0));
        steps.add(new Step("CABINET", portalLinkRepository.countByOwnerId(tenant) > 0));
        steps.add(new Step("TELEGRAM", owner.getTelegramChatId() != null));
        if (owner.getRole() == Role.OWNER) {
            steps.add(new Step("TEAM", !userAccountRepository.findByAgencyOwnerId(tenant).isEmpty()));
        }
        steps.add(new Step("PAYMENT_DETAILS",
                owner.getPaymentDetails() != null && !owner.getPaymentDetails().isBlank()));
        boolean allDone = steps.stream().allMatch(Step::done);
        return new FirstSteps(!owner.isFirstStepsHidden() && !allDone, steps);
    }

    @PostMapping("/api/v1/me/first-steps/hide")
    @Transactional
    public FirstSteps hide(@AuthenticationPrincipal SecurityUser currentUser) {
        if (RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            ownerOf(currentUser).hideFirstSteps();
        }
        return new FirstSteps(false, List.of());
    }

    private UserAccount ownerOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }
}
