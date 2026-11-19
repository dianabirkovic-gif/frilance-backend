package com.frilanceos.backend.targets.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public final class CreativeRequests {

    private CreativeRequests() {
    }

    /** Renaming a creative and (re)tying it to a campaign of the same client; null campaign unties it. */
    public record UpdateCreativeRequest(
            @NotBlank @Size(max = 255) String name,
            UUID campaignId
    ) {
    }
}
