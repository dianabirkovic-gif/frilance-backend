package com.frilanceos.backend.clientwork;

import java.util.UUID;

/** The team marked a client's «Новий запит» done. {@code linkId}: who sent it; null for older requests. */
public record RequestDoneEvent(UUID tenantId, UUID clientId, String title, UUID linkId) {
}
