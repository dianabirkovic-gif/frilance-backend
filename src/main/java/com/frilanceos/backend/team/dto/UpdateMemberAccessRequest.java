package com.frilanceos.backend.team.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * Owner-only body for {@code PATCH /api/v1/team/{id}/access}. Replaces the
 * member's whole matrix rather than patching one section, so two owners
 * editing at once can't interleave into a matrix neither of them chose —
 * every {@link AppSection} must be present, same rule as
 * {@link InviteTeamMemberRequest}.
 */
public record UpdateMemberAccessRequest(@NotNull Map<AppSection, AccessLevel> access) {
}
