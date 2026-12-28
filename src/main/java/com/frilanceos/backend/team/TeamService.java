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
import com.frilanceos.backend.clients.ClientAssignee;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.team.dto.DeactivateMemberRequest;
import com.frilanceos.backend.team.dto.DeactivateMemberResponse;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import com.frilanceos.backend.team.dto.TeamMemberResponse;
import com.frilanceos.backend.team.dto.UpdateMemberAccessRequest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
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
    private final ClientAssigneeRepository clientAssigneeRepository;
    private final com.frilanceos.backend.clients.ClientRepository clientRepository;

    public TeamService(UserAccountRepository userAccountRepository, TeamMemberRepository teamMemberRepository,
                        PasswordEncoder passwordEncoder, ClientAssigneeRepository clientAssigneeRepository,
                        com.frilanceos.backend.clients.ClientRepository clientRepository) {
        this.clientRepository = clientRepository;
        this.userAccountRepository = userAccountRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.passwordEncoder = passwordEncoder;
        this.clientAssigneeRepository = clientAssigneeRepository;
    }

    /**
     * Owner-only, like every other endpoint here. The roster is not innocuous
     * reading: it carries each member's email, their pending/active status and
     * their full access matrix — i.e. exactly which sections are worth
     * attacking and who is still unclaimed.
     */
    @Transactional(readOnly = true)
    public List<TeamMemberResponse> listTeam(SecurityUser currentUser) {
        requireOwner(currentUser, "Only the agency owner can view the team");

        UUID tenantId = TenantContext.currentTenantId();
        return userAccountRepository.findByAgencyOwnerId(tenantId).stream()
                // Someone who deleted their own account has left; the roster is for people the owner manages.
                .filter(user -> user.getStatus() != UserStatus.DELETED)
                .map(this::toResponse)
                .toList();
    }

    /**
     * The team module's single authorization gate. Checks the account behind
     * the token still exists as well as the role on it: tokens live 24h and
     * {@link #revoke} deletes outright, so a role claim alone would keep a
     * deleted account working for the rest of its token's life — the very
     * window revoke exists to close.
     */
    private void requireOwner(SecurityUser currentUser, String message) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).canManageTeam()
                || !userAccountRepository.existsById(currentUser.getUserId())) {
            throw ApiException.forbidden(message);
        }
    }

    @Transactional
    public InviteTeamMemberResponse invite(SecurityUser currentUser, InviteTeamMemberRequest request) {
        requireOwner(currentUser, "Only the agency owner can invite team members");
        if (!INVITABLE_ROLES.contains(request.role())) {
            throw ApiException.badRequest(
                    "Role must be one of " + INVITABLE_ROLES.stream().map(Role::name).sorted().toList());
        }
        if (userAccountRepository.existsByEmailIgnoreCase(request.email().trim())) {
            throw ApiException.conflict("Email is already registered");
        }
        MemberAccess access = validAccess(request.access());

        UUID tenantId = TenantContext.currentTenantId();
        String placeholderPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        String inviteToken = UUID.randomUUID().toString();
        // Stored like a sign-up's (trimmed, lower-case), so the invitee's own typing of it matches.
        UserAccount user = new UserAccount(request.email().trim().toLowerCase(Locale.ROOT), placeholderPasswordHash, request.fullName(),
                request.role(), WorkMode.AGENCY, tenantId, UserStatus.INVITED, passwordEncoder.encode(inviteToken),
                access);
        userAccountRepository.save(user);

        TeamMember member = new TeamMember(tenantId, request.fullName(), request.role(), 0, 0, user.getId());
        teamMemberRepository.save(member);

        return new InviteTeamMemberResponse(toResponse(user, member), inviteToken);
    }

    /**
     * Owner-only: cancels a still-pending invite by deleting the account
     * outright — the only way to undo a bad one, since re-inviting the same
     * email 409s while the old account still exists. Also the recovery path
     * if an invite is hijacked (see freelance-all/new-requirements.md):
     * revoke, then re-invite with a fresh token.
     *
     * <p>INVITED only, deliberately. Requirement #9 scopes this to pending
     * invites and the UI only offers it on INVITED rows; deleting an ACTIVE
     * teammate is a different feature that has to decide what happens to the
     * clients assigned to them, and it should not arrive by accident through
     * an endpoint that was built to fix typos.
     *
     * <p>{@code userId} is what {@code TeamMemberResponse.id} actually is
     * (see {@code toResponse}) — the {@code UserAccount}'s id, not the
     * {@code TeamMember} row's own primary key.
     */
    @Transactional
    public void revoke(SecurityUser currentUser, UUID userId) {
        requireOwner(currentUser, "Only the agency owner can remove team members");

        UUID tenantId = TenantContext.currentTenantId();
        UserAccount user = tenantMember(userId, tenantId);
        if (user.getStatus() != UserStatus.INVITED) {
            throw ApiException.badRequest("Only a pending invite can be revoked");
        }

        teamMemberRepository.findByUserIdAndOwnerId(userId, tenantId)
                .ifPresent(teamMemberRepository::delete);
        userAccountRepository.deleteById(userId);
    }

    /**
     * Owner-only «Виключити працівника»: people leave agencies, and their work must not leave
     * with them. The account stays (posts, finances and client history keep pointing at it) but
     * can no longer sign in, and a token it already holds stops working on its next request
     * ({@code JwtAuthenticationFilter}). Their clients go to {@code replacementUserId} when the
     * owner names one; either way the removed person is no longer staffed on any client. They
     * drop out of the workload card and of every member picker; the roster keeps them, marked,
     * so the owner can give access back with {@link #reactivate}.
     */
    @Transactional
    public DeactivateMemberResponse deactivate(SecurityUser currentUser, UUID userId, DeactivateMemberRequest request) {
        requireOwner(currentUser, "Only the agency owner can remove team members");
        UUID tenantId = TenantContext.currentTenantId();
        UserAccount user = tenantMember(userId, tenantId);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw ApiException.badRequest(user.getStatus() == UserStatus.INVITED
                    ? "A pending invite is cancelled, not removed"
                    : "This member is already removed");
        }

        UUID replacementId = request != null ? request.replacementUserId() : null;
        UserAccount replacement = null;
        if (replacementId != null) {
            if (replacementId.equals(userId)) {
                throw ApiException.badRequest("Choose someone else to take over the clients");
            }
            replacement = replacementId.equals(tenantId)
                    ? userAccountRepository.findById(tenantId).orElseThrow()
                    : tenantMember(replacementId, tenantId);
            if (replacement.getStatus() != UserStatus.ACTIVE) {
                throw ApiException.badRequest("The person taking over the clients must be an active member");
            }
        }

        List<ClientAssignee> staffed = clientAssigneeRepository.findByOwnerIdAndUserId(tenantId, userId);
        for (ClientAssignee assignment : staffed) {
            if (replacement != null && !clientAssigneeRepository.existsByOwnerIdAndClientIdAndUserId(
                    tenantId, assignment.getClientId(), replacement.getId())) {
                clientAssigneeRepository.save(new ClientAssignee(tenantId, assignment.getClientId(), replacement.getId()));
            }
        }
        clientAssigneeRepository.deleteAll(staffed);

        user.deactivate();
        teamMemberRepository.findByUserIdAndOwnerId(userId, tenantId).ifPresent(teamMemberRepository::delete);

        return new DeactivateMemberResponse(toResponse(user, null), staffed.size(),
                replacement != null ? replacement.getFullName() : null);
    }

    /** Owner-only: gives a removed member their access back, with the password and grants they had. */
    @Transactional
    public TeamMemberResponse reactivate(SecurityUser currentUser, UUID userId) {
        requireOwner(currentUser, "Only the agency owner can give access back");
        UUID tenantId = TenantContext.currentTenantId();
        UserAccount user = tenantMember(userId, tenantId);
        if (user.getStatus() != UserStatus.DEACTIVATED) {
            throw ApiException.badRequest("This member was not removed");
        }
        user.reactivate();
        TeamMember member = teamMemberRepository.findByUserIdAndOwnerId(userId, tenantId)
                .orElseGet(() -> teamMemberRepository.save(
                        new TeamMember(tenantId, user.getFullName(), user.getRole(), 0, 0, user.getId())));
        return toResponse(user, member);
    }

    /**
     * Owner-only: replaces a member's whole section matrix. Takes effect on
     * their very next request — {@code AccessService} reads grants from the
     * database rather than from their token, so there is no window where a
     * revoked section stays reachable until they log in again.
     *
     * <p>Scoped to the tenant's own accounts, so an owner cannot reach an
     * account in another agency by id. Only invited members have stored
     * grants at all: an OWNER/FREELANCER's access is implied by owning the
     * tenant, so there is nothing here to edit and the attempt is rejected
     * rather than silently writing grants that {@code effectiveAccess} will
     * always override.
     */
    @Transactional
    public TeamMemberResponse updateAccess(SecurityUser currentUser, UUID userId, UpdateMemberAccessRequest request) {
        requireOwner(currentUser, "Only the agency owner can change access");
        MemberAccess access = validAccess(request.access());

        UUID tenantId = TenantContext.currentTenantId();
        UserAccount user = tenantMember(userId, tenantId);
        if (RoleAccessPolicy.forRole(user.getRole()).ownsTenant()) {
            throw ApiException.badRequest("An account that owns the tenant already has full access");
        }

        user.replaceAccess(access);

        return toResponse(user);
    }

    /**
     * Both mutations key off {@code user_account}, which is what the roster is
     * built from — not off {@code team_member}, which only {@link #invite}
     * ever links. Keying off the join row meant any account that reached the
     * tenant another way (the demo seed in V4, for one) listed in the UI with
     * an edit button that could only ever 404.
     */
    /** «Скільки клієнтів може вести»: 1 to 100, or null to clear it. Owner only. */
    @org.springframework.transaction.annotation.Transactional
    public TeamMemberResponse updateNorm(SecurityUser currentUser, UUID userId, Integer norm) {
        requireOwner(currentUser, "Only the agency owner can set the norm");
        if (norm != null && (norm < 1 || norm > 100)) {
            throw ApiException.badRequest("The norm is from 1 to 100 clients");
        }
        UserAccount user = tenantMember(userId, TenantContext.currentTenantId());
        user.setClientNorm(norm);
        return toResponse(user);
    }

    private UserAccount tenantMember(UUID userId, UUID tenantId) {
        return userAccountRepository.findByIdAndAgencyOwnerId(userId, tenantId)
                .orElseThrow(() -> ApiException.notFound("Team member not found"));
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
        return toResponse(user, teamMemberRepository.findByUserIdAndOwnerId(user.getId(), user.tenantId())
                .orElse(null));
    }

    /**
     * The clients a person is staffed on are counted from the clients themselves, archived ones left
     * out, the same way «Огляд» counts them (the stored team_member figures were never updated); the
     * load is that count against their norm.
     */
    private TeamMemberResponse toResponse(UserAccount user, TeamMember member) {
        java.util.Set<UUID> live = clientRepository.findByOwnerId(user.tenantId()).stream()
                .filter(client -> client.getStatus() != com.frilanceos.backend.clients.ClientStatus.ARCHIVED)
                .map(com.frilanceos.backend.clients.Client::getId)
                .collect(java.util.stream.Collectors.toSet());
        int clientCount = (int) clientAssigneeRepository.findByOwnerIdAndUserId(user.tenantId(), user.getId()).stream()
                .filter(assignee -> live.contains(assignee.getClientId()))
                .count();
        Integer norm = user.getClientNorm();
        int loadPercent = norm == null || norm <= 0 ? 0 : Math.round(clientCount * 100f / norm);
        return new TeamMemberResponse(user.getId(), user.getFullName(), user.getEmail(), user.getRole(),
                user.getStatus(), loadPercent, clientCount, effectiveAccess(user).levels(), user.getClientNorm());
    }
}
