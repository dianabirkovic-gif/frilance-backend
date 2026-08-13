package com.frilanceos.backend.team;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.MemberAccess;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import com.frilanceos.backend.team.dto.TeamMemberResponse;
import com.frilanceos.backend.team.dto.UpdateMemberAccessRequest;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Requirements #6-8 and #10 in {@code freelance-all/new-requirements.md}:
 * lets the agency owner invite individual PM/SMM/Targetolog accounts, ahead
 * of the SRS's shared-team-password baseline for those roles, and choose
 * what each of them may reach.
 *
 * <p>Access is per member, not per role: the owner picks NONE/READ/FULL for
 * every {@link AppSection} at invite time and can change it afterwards via
 * {@link #updateAccess}. {@link RoleAccessPolicy} no longer decides section
 * access for an invited member — it is down to who owns the tenant, who can
 * manage the team, and FR-05's client scoping.
 */
@Service
public class TeamService {

    private static final Set<Role> INVITABLE_ROLES = Set.of(Role.PROJECT_MANAGER, Role.SMM, Role.TARGETOLOGIST);

    private final UserAccountRepository userAccountRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final PasswordEncoder passwordEncoder;

    public TeamService(UserAccountRepository userAccountRepository, TeamMemberRepository teamMemberRepository,
                        PasswordEncoder passwordEncoder) {
        this.userAccountRepository = userAccountRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public List<TeamMemberResponse> listTeam() {
        UUID tenantId = TenantContext.currentTenantId();
        return userAccountRepository.findByAgencyOwnerId(tenantId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public InviteTeamMemberResponse invite(SecurityUser currentUser, InviteTeamMemberRequest request) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).canManageTeam()) {
            throw ApiException.forbidden("Only the agency owner can invite team members");
        }
        if (!INVITABLE_ROLES.contains(request.role())) {
            throw ApiException.badRequest(
                    "Role must be one of " + INVITABLE_ROLES.stream().map(Role::name).sorted().toList());
        }
        if (userAccountRepository.existsByEmail(request.email())) {
            throw ApiException.conflict("Email is already registered");
        }
        MemberAccess access = validAccess(request.access());

        UUID tenantId = TenantContext.currentTenantId();
        String placeholderPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        String inviteToken = UUID.randomUUID().toString();
        UserAccount user = new UserAccount(request.email(), placeholderPasswordHash, request.fullName(),
                request.role(), WorkMode.AGENCY, tenantId, UserStatus.INVITED, passwordEncoder.encode(inviteToken),
                access);
        userAccountRepository.save(user);

        TeamMember member = new TeamMember(tenantId, request.fullName(), request.role(), 0, 0, user.getId());
        teamMemberRepository.save(member);

        return new InviteTeamMemberResponse(toResponse(user, member), inviteToken);
    }

    /**
     * Owner-only: deletes a team member's account outright — the only way to
     * undo a bad invite, since re-inviting the same email 409s while the old
     * account still exists. Also the recovery path if an invite is
     * hijacked (see freelance-all/new-requirements.md): revoke, then
     * re-invite with a fresh token.
     *
     * <p>{@code userId} is what {@code TeamMemberResponse.id} actually is
     * (see {@code toResponse}) — the linked {@code UserAccount}'s id, not
     * this row's own {@code TeamMember} primary key.
     */
    @Transactional
    public void revoke(SecurityUser currentUser, UUID userId) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).canManageTeam()) {
            throw ApiException.forbidden("Only the agency owner can remove team members");
        }

        UUID tenantId = TenantContext.currentTenantId();
        TeamMember member = teamMemberRepository.findByUserIdAndOwnerId(userId, tenantId)
                .orElseThrow(() -> ApiException.notFound("Team member not found"));

        teamMemberRepository.delete(member);
        userAccountRepository.deleteById(userId);
    }

    /**
     * Owner-only: replaces a member's whole section matrix. Takes effect on
     * their very next request — {@code AccessService} reads grants from the
     * database rather than from their token, so there is no window where a
     * revoked section stays reachable until they log in again.
     *
     * <p>Scoped to the tenant's own {@code team_member} rows, so an owner
     * cannot reach an account in another agency by id. Only invited members
     * have stored grants at all: an OWNER/FREELANCER's access is implied by
     * owning the tenant and has no row here to edit.
     */
    @Transactional
    public TeamMemberResponse updateAccess(SecurityUser currentUser, UUID userId, UpdateMemberAccessRequest request) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).canManageTeam()) {
            throw ApiException.forbidden("Only the agency owner can change access");
        }
        MemberAccess access = validAccess(request.access());

        UUID tenantId = TenantContext.currentTenantId();
        TeamMember member = teamMemberRepository.findByUserIdAndOwnerId(userId, tenantId)
                .orElseThrow(() -> ApiException.notFound("Team member not found"));
        UserAccount user = userAccountRepository.findById(userId)
                .orElseThrow(() -> ApiException.notFound("Team member not found"));

        user.replaceAccess(access);

        return toResponse(user, member);
    }

    /**
     * A section left out of the request would silently become NONE (see
     * {@link MemberAccess}), which reads as "the owner revoked it" when it
     * actually means "the client is out of date with the section list" —
     * worth a 400 rather than a surprise lockout.
     */
    /** Mirrors {@code AccessService#accessFor}: an owner has no stored grants because owning the tenant is the grant. */
    private MemberAccess effectiveAccess(UserAccount user) {
        return RoleAccessPolicy.forRole(user.getRole()).ownsTenant()
                ? MemberAccess.uniform(AccessLevel.FULL)
                : user.getAccess();
    }

    private MemberAccess validAccess(Map<AppSection, AccessLevel> access) {
        List<AppSection> missing = Arrays.stream(AppSection.values())
                .filter(section -> access.get(section) == null)
                .toList();
        if (!missing.isEmpty()) {
            throw ApiException.badRequest("Access must be specified for every section, missing: " + missing);
        }
        return new MemberAccess(access);
    }

    private TeamMemberResponse toResponse(UserAccount user) {
        return toResponse(user, teamMemberRepository.findByUserId(user.getId()).orElse(null));
    }

    private TeamMemberResponse toResponse(UserAccount user, TeamMember member) {
        int loadPercent = member != null ? member.getLoadPercent() : 0;
        int clientCount = member != null ? member.getClientCount() : 0;
        return new TeamMemberResponse(user.getId(), user.getFullName(), user.getEmail(), user.getRole(),
                user.getStatus(), loadPercent, clientCount, effectiveAccess(user).levels());
    }
}
