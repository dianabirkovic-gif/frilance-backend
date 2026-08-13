package com.frilanceos.backend.team.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserStatus;
import java.util.Map;
import java.util.UUID;

/**
 * {@code access} is what the roster's per-member matrix renders and what the
 * owner's edit dialog opens with. Visible to every tenant member, same as
 * the rest of this DTO — it says what a colleague may open, which is not a
 * secret, and no grant can be changed except through the owner-only
 * {@code PATCH /api/v1/team/{id}/access}.
 */
public record TeamMemberResponse(
        UUID id,
        String fullName,
        String email,
        Role role,
        UserStatus status,
        int loadPercent,
        int clientCount,
        Map<AppSection, AccessLevel> access
) {
}
