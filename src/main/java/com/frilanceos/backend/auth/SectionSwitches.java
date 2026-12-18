package com.frilanceos.backend.auth;

import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turning whole sections on and off for a tenant: an SMM-only freelancer
 * does not need Targeting, a targetologist working alone does not need the
 * content plan. Only the tenant owner (OWNER or FREELANCER) changes it; per
 * member access inside an agency stays where it was, in Team.
 *
 * <p>Clients are never switchable: every other section hangs off a client.
 */
@Service
public class SectionSwitches {

    public static final Set<AppSection> SWITCHABLE =
            EnumSet.of(AppSection.CONTENT, AppSection.TARGET, AppSection.FINANCE);

    public record SectionSettings(List<String> switchable, List<String> disabled) {
    }

    private final UserAccountRepository userAccountRepository;
    private final AccessService accessService;

    public SectionSwitches(UserAccountRepository userAccountRepository, AccessService accessService) {
        this.userAccountRepository = userAccountRepository;
        this.accessService = accessService;
    }

    @Transactional(readOnly = true)
    public SectionSettings get(SecurityUser currentUser) {
        return toDto(accessService.disabledSectionsOf(currentUser.getTenantId()));
    }

    @Transactional
    public SectionSettings update(SecurityUser currentUser, List<AppSection> disabled) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the owner can switch sections on and off");
        }
        Set<AppSection> requested = EnumSet.noneOf(AppSection.class);
        if (disabled != null) {
            for (AppSection section : disabled) {
                if (section == null || !SWITCHABLE.contains(section)) {
                    throw ApiException.badRequest("This section cannot be switched off");
                }
                requested.add(section);
            }
        }
        if (requested.contains(AppSection.CONTENT) && requested.contains(AppSection.TARGET)) {
            throw ApiException.badRequest("Keep the content plan or targeting on");
        }
        UserAccount owner = userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
        owner.setDisabledSections(requested);
        return toDto(requested);
    }

    private static SectionSettings toDto(Set<AppSection> disabled) {
        return new SectionSettings(
                SWITCHABLE.stream().map(Enum::name).toList(),
                disabled.stream().filter(SWITCHABLE::contains).map(Enum::name).toList());
    }
}
