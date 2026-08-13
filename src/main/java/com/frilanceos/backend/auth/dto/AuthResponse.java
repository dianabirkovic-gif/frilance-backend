package com.frilanceos.backend.auth.dto;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import java.util.Map;

/**
 * {@code access} is the caller's own section grants, sent so the frontend
 * can hide a section they may not open and render a READ one without its
 * create/update controls. A convenience for the UI, never the enforcement
 * point — every guarded endpoint re-checks through {@code AccessService}.
 * Since the owner can change it mid-session, the client refreshes it via
 * {@code GET /api/v1/auth/me} rather than trusting the login-time copy
 * forever.
 */
public record AuthResponse(String accessToken, String fullName, Role role,
                            Map<AppSection, AccessLevel> access) {
}
