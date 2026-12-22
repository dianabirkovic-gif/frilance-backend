package com.frilanceos.backend.clientwork;

import java.util.UUID;

/** A client sent «Новий запит» from their cabinet. Published inside the request's transaction. */
public record ClientRequestEvent(UUID tenantId, UUID clientId, String clientName, String title, String details,
                                 boolean urgent, String by) {
}
