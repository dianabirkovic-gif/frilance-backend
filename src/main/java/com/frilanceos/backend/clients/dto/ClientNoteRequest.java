package com.frilanceos.backend.clients.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Plain text, not markup — a note is rendered as text everywhere, so there is nothing to sanitize. */
public record ClientNoteRequest(
        @NotBlank @Size(max = 5000) String body
) {
}
