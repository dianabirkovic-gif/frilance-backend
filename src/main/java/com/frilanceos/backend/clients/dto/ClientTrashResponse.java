package com.frilanceos.backend.clients.dto;

import java.time.Instant;
import java.util.List;

/** DTOs behind the Кошик (trash) view of the Clients screen. */
public final class ClientTrashResponse {

    private ClientTrashResponse() {
    }

    public record TrashedClientDto(
            String id,
            String name,
            String niche,
            Instant deletedAt,
            /** Who moved it here; null if that member has since been revoked and the name was not recorded. */
            String deletedByName,
            /** When the daily purge will delete it for good if nobody restores it first. */
            Instant purgeAt
    ) {
    }

    public record TrashDto(List<TrashedClientDto> clients, int retentionDays) {
    }

    /** What emptying the trash removed. */
    public record EmptyTrashResultDto(int purged) {
    }
}
