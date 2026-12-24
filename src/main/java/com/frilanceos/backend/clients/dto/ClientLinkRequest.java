package com.frilanceos.backend.clients.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A named link for «Файли»; an empty title falls back to the site's name. */
public record ClientLinkRequest(
        @Size(max = 200) String title,
        @NotBlank @Size(max = 2000) String url
) {
}
