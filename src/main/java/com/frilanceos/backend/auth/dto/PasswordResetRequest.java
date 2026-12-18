package com.frilanceos.backend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/** Asks for a reset link to be mailed. The answer never says whether the account exists. */
public record PasswordResetRequest(@NotBlank @Email String email) {
}
