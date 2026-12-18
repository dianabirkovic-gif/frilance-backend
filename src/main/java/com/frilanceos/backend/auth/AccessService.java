package com.frilanceos.backend.auth;

import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single place that answers "may this user open / change this section?"
 * (requirement #10). Any service guarding a section calls
 * {@link #requireView} / {@link #requireEdit} rather than reading roles or
 * grants itself — same convention {@link RoleAccessPolicy} established for
 * the role-derived flags that are left.
 *
 * <p>Grants are read from the database on each check rather than carried in
 * the JWT: the owner can change a member's access at any time, and a claim
 * baked into a 24h token would keep the old answer alive for the rest of
 * that token's life. That is one small primary-key lookup per guarded call.
 */
@Service
public class AccessService {

    private final UserAccountRepository userAccountRepository;

    public AccessService(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    /**
     * An OWNER/FREELANCER is their own tenant, so their access is full by
     * construction and never read from storage — see
     * {@link RoleAccessPolicy.Access#ownsTenant()}.
     */
    @Transactional(readOnly = true)
    public MemberAccess accessFor(SecurityUser currentUser) {
        MemberAccess granted;
        if (RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            granted = MemberAccess.uniform(AccessLevel.FULL);
        } else {
            granted = userAccountRepository.findById(currentUser.getUserId())
                    .map(UserAccount::getAccess)
                    // The token is valid but the account behind it is gone — the owner
                    // revoked it mid-session (TeamService#revoke deletes outright).
                    .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
        }
        return withoutDisabledSections(granted, disabledSectionsOf(currentUser.getTenantId()));
    }

    /**
     * What the tenant owner has switched off for the whole tenant (an
     * SMM-only freelancer hiding Targeting, an agency without ads). A switched
     * off section reads as {@link AccessLevel#NONE} for everyone in it, the
     * owner included, so the menu, the overview and the API all agree.
     */
    @Transactional(readOnly = true)
    public Set<AppSection> disabledSectionsOf(UUID tenantId) {
        if (tenantId == null) {
            return EnumSet.noneOf(AppSection.class);
        }
        return userAccountRepository.findById(tenantId)
                .map(UserAccount::getDisabledSections)
                .orElseGet(() -> EnumSet.noneOf(AppSection.class));
    }

    private static MemberAccess withoutDisabledSections(MemberAccess granted, Set<AppSection> disabled) {
        if (disabled.isEmpty()) {
            return granted;
        }
        Map<AppSection, AccessLevel> levels = new EnumMap<>(granted.levels());
        for (AppSection section : disabled) {
            if (SectionSwitches.SWITCHABLE.contains(section)) {
                levels.put(section, AccessLevel.NONE);
            }
        }
        return new MemberAccess(levels);
    }

    public void requireView(SecurityUser currentUser, AppSection section) {
        if (!accessFor(currentUser).canView(section)) {
            throw ApiException.forbidden("No access to " + section.name().toLowerCase());
        }
    }

    public void requireEdit(SecurityUser currentUser, AppSection section) {
        if (!accessFor(currentUser).canEdit(section)) {
            throw ApiException.forbidden("Read-only access to " + section.name().toLowerCase());
        }
    }
}
