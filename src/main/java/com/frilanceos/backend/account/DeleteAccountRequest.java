package com.frilanceos.backend.account;

import jakarta.validation.constraints.NotBlank;

/** The account's password, asked again so a phone left unlocked can't delete an agency. */
public record DeleteAccountRequest(@NotBlank String password) {
}
