package com.frilanceos.backend.auth.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import java.util.Map;

/**
 * {@code GET /api/v1/auth/me} — {@link AuthResponse} minus the token, so a
 * client holding a still-valid token can re-read its own profile and, more
 * to the point, its current section grants after the owner has edited them
 * (see {@code TeamService#updateAccess}).
 */
public record CurrentUserResponse(String fullName, Role role, Map<AppSection, AccessLevel> access) {
}
