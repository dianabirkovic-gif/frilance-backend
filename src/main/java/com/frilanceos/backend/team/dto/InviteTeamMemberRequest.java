package com.frilanceos.backend.team.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * Owner-only: invites a named individual as PROJECT_MANAGER, SMM or
 * TARGETOLOGIST (see {@code TeamService#invite}). No password field — the
 * invitee sets their own via {@code ClaimInviteRequest}.
 *
 * <p>{@code access} is the owner's per-section grant for this member, and is
 * the whole of what they will be allowed to do (requirement #10) — the role
 * is a label plus FR-05's client scoping, not an access level. Every
 * {@link AppSection} must be present: {@code TeamService#invite} rejects a
 * partial matrix rather than quietly defaulting the gaps, so a client that
 * forgets a section finds out instead of silently granting NONE.
 */
public record InviteTeamMemberRequest(
        @NotBlank String fullName,
        @NotBlank @Email String email,
        @NotNull Role role,
        @NotNull Map<AppSection, AccessLevel> access
) {
}
