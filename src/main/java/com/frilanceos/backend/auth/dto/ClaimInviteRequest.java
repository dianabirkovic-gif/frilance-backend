package com.frilanceos.backend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Activates an INVITED account created by {@code TeamService#invite}. Email
 * alone does not prove the invitee is who they claim: {@code GET /api/v1/team}
 * shows every pending invitee's email to the whole tenant, so {@code token}
 * (the one-time secret the owner received from the invite response and
 * relayed out-of-band) is required too — see {@code AuthService#claimInvite}.
 */
public record ClaimInviteRequest(
        @NotBlank @Email String email,
        @NotBlank String token,
        @NotBlank @Size(min = 6, message = "must be at least 6 characters") String password
) {
}
