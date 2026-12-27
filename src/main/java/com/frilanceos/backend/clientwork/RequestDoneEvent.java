package com.frilanceos.backend.clientwork;

import java.util.UUID;

/**
 * The team answered a client's «Новий запит»: marked it done, said it can't be done, or wrote a reply.
 * {@code linkId}: who sent it; null for older requests. {@code reply}: the team's words, or null.
 */
public record RequestDoneEvent(UUID tenantId, UUID clientId, String title, UUID linkId, Kind kind, String reply) {

    public enum Kind { DONE, DECLINED, REPLY }

    public RequestDoneEvent(UUID tenantId, UUID clientId, String title, UUID linkId) {
        this(tenantId, clientId, title, linkId, Kind.DONE, null);
    }
}
