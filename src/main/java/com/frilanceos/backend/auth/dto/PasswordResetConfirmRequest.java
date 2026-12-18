package com.frilanceos.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code token} is the secret from the mailed link; same password rule as registration. */
public record PasswordResetConfirmRequest(
        @NotBlank String token,
        @NotBlank @Size(min = 6, message = "must be at least 6 characters") String newPassword
) {
}
