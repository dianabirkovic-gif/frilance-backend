package com.frilanceos.backend.team.dto;

import java.util.UUID;

/**
 * «Виключити працівника». {@code replacementUserId}, when given, takes over every client the
 * removed member was staffed on (the owner's own id is allowed: they run accounts too). Null
 * leaves those clients without this person, for the owner to staff later.
 */
public record DeactivateMemberRequest(UUID replacementUserId) {
}
