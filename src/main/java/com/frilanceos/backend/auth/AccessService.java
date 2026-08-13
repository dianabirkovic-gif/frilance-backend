package com.frilanceos.backend.auth;

import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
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
        if (RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            return MemberAccess.uniform(AccessLevel.FULL);
        }
        return userAccountRepository.findById(currentUser.getUserId())
                .map(UserAccount::getAccess)
                // The token is valid but the account behind it is gone — the owner
                // revoked it mid-session (TeamService#revoke deletes outright).
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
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
