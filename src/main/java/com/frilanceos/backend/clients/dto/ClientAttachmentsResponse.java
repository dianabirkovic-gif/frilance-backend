package com.frilanceos.backend.clients.dto;

import java.time.Instant;

/** DTOs behind the client card's «Нотатки» and «Файли» tabs. */
public final class ClientAttachmentsResponse {

    private ClientAttachmentsResponse() {
    }

    public record ClientNoteDto(
            String id,
            String body,
            String authorName,
            Instant createdAt,
            Instant updatedAt,
            /** The caller wrote it, or owns the agency — may edit and delete. Derived here so the UI never guesses. */
            boolean canModify
    ) {
    }

    public record ClientLinkDto(
            String id,
            String title,
            String url,
            String addedByName,
            Instant createdAt,
            boolean canDelete
    ) {
    }

    public record ClientFileDto(
            String id,
            String name,
            String contentType,
            long sizeBytes,
            String uploadedByName,
            Instant createdAt,
            boolean canDelete
    ) {
    }
}
