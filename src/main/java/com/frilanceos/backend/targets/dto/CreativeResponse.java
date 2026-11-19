package com.frilanceos.backend.targets.dto;

import com.frilanceos.backend.targets.dto.TargetResponse.TargetClientDto;
import java.time.Instant;
import java.util.List;

/** DTOs behind the Креативи tab. */
public final class CreativeResponse {

    private CreativeResponse() {
    }

    public record CreativeDto(
            String id,
            String clientId,
            String campaignId,
            String name,
            String kind,
            String originalName,
            String contentType,
            long sizeBytes,
            String uploadedByName,
            Instant createdAt,
            /** The caller uploaded it or owns the agency — decided server-side, never guessed by the UI. */
            boolean canModify
    ) {
    }

    /** {@code campaigns} is the picker for tying a creative to one; same visibility as the list. */
    public record CreativeListDto(
            String selectedClientId,
            List<TargetClientDto> clients,
            List<CampaignOptionDto> campaigns,
            List<CreativeDto> creatives
    ) {
    }

    public record CampaignOptionDto(String id, String clientId, String name) {
    }
}
