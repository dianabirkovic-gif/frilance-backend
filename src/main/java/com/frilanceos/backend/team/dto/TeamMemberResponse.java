package com.frilanceos.backend.team.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserStatus;
import java.util.Map;
import java.util.UUID;

/**
 * {@code access} is what the roster's per-member matrix renders and what the
 * owner's edit dialog opens with.
 *
 * <p>Owner-only, along with every other endpoint in the team module. This
 * previously claimed the roster was "not a secret" and served it to any
 * authenticated member — but between them these fields name every colleague,
 * their email, whether their invite is still unclaimed, and exactly which
 * sections each one can reach. That is a target list, and there is no reason
 * a teammate needs it.
 */
public record TeamMemberResponse(
        UUID id,
        String fullName,
        String email,
        Role role,
        UserStatus status,
        int loadPercent,
        int clientCount,
        Map<AppSection, AccessLevel> access,
        /** How many clients they can handle; null until the owner sets it. */
        Integer clientNorm
) {
}
