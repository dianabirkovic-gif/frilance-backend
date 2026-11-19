package com.frilanceos.backend.auth;

import java.util.EnumMap;
import java.util.Map;

/**
 * What a role grants on its own, independently of the per-member section
 * matrix.
 *
 * <p>Section access (Clients / Content / Target / Finance / Analytics) is
 * <em>not</em> here anymore: the agency owner sets it per member (see
 * {@link MemberAccess} and {@code TeamService#invite}), and those stored
 * grants are the whole answer for an invited PM/SMM/Targetolog — see
 * {@code freelance-all/new-requirements.md} #10, which supersedes the
 * role-only model #8 described.
 *
 * <p>What stays role-derived, and why:
 * <ul>
 *   <li>{@link Access#ownsTenant()} — an OWNER or FREELANCER <em>is</em> the
 *       tenant, so their access is full by construction and is never stored
 *       as grants (there is nobody above them to grant it).</li>
 *   <li>{@link Access#canManageTeam()} — inviting members and editing their
 *       access is the owner's power over the tenant, not a section of the
 *       product that can be handed out.</li>
 *   <li>{@link Access#canViewTeamWorkload()} — who sees how loaded each member
 *       is on the Overview: the owner and the project manager, whose job it is
 *       to balance it. Not a section and not the team roster — a PM still cannot
 *       invite or edit anyone.</li>
 *   <li>{@link Access#allClients()} — row-level scoping from FR-05's
 *       acceptance criterion ("SMM-спеціаліст бачить у списку лише
 *       прикріплених до нього клієнтів"). Orthogonal to the None/Read/Full
 *       axis: the grant decides whether the Clients tab opens at all, this
 *       decides how much of it the member sees once it does.</li>
 * </ul>
 */
public final class RoleAccessPolicy {

    public record Access(boolean ownsTenant, boolean allClients, boolean canManageTeam,
                         boolean canViewTeamWorkload) {
    }

    private static final Map<Role, Access> POLICY = new EnumMap<>(Role.class);

    /**
     * What the invite form pre-fills for a role, and what the V9 migration
     * backfilled for members who existed before grants did. Chosen to
     * preserve each role's effective access as of that change rather than to
     * look tidy — the owner overrides any of it per member.
     */
    private static final Map<Role, MemberAccess> DEFAULT_ACCESS = new EnumMap<>(Role.class);

    static {
        POLICY.put(Role.OWNER, new Access(true, true, true, true));
        POLICY.put(Role.PROJECT_MANAGER, new Access(false, true, false, true));
        POLICY.put(Role.SMM, new Access(false, false, false, false));
        POLICY.put(Role.TARGETOLOGIST, new Access(false, false, false, false));
        // A freelancer has no team to load-balance, so there is nothing to show.
        POLICY.put(Role.FREELANCER, new Access(true, true, false, false));

        DEFAULT_ACCESS.put(Role.OWNER, MemberAccess.uniform(AccessLevel.FULL));
        DEFAULT_ACCESS.put(Role.FREELANCER, MemberAccess.uniform(AccessLevel.FULL));
        DEFAULT_ACCESS.put(Role.PROJECT_MANAGER, access(AccessLevel.FULL, AccessLevel.FULL, AccessLevel.NONE,
                AccessLevel.NONE, AccessLevel.NONE));
        DEFAULT_ACCESS.put(Role.SMM, access(AccessLevel.FULL, AccessLevel.FULL, AccessLevel.NONE,
                AccessLevel.NONE, AccessLevel.NONE));
        DEFAULT_ACCESS.put(Role.TARGETOLOGIST, access(AccessLevel.FULL, AccessLevel.NONE, AccessLevel.FULL,
                AccessLevel.NONE, AccessLevel.NONE));
    }

    private RoleAccessPolicy() {
    }

    public static Access forRole(Role role) {
        Access access = POLICY.get(role);
        if (access == null) {
            throw new IllegalArgumentException("No access policy defined for role " + role);
        }
        return access;
    }

    public static MemberAccess defaultAccessFor(Role role) {
        MemberAccess access = DEFAULT_ACCESS.get(role);
        if (access == null) {
            throw new IllegalArgumentException("No default access defined for role " + role);
        }
        return access;
    }

    private static MemberAccess access(AccessLevel clients, AccessLevel content, AccessLevel target,
                                        AccessLevel finance, AccessLevel analytics) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        levels.put(AppSection.CLIENTS, clients);
        levels.put(AppSection.CONTENT, content);
        levels.put(AppSection.TARGET, target);
        levels.put(AppSection.FINANCE, finance);
        levels.put(AppSection.ANALYTICS, analytics);
        return new MemberAccess(levels);
    }
}
