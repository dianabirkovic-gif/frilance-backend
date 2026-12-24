package com.frilanceos.backend.contentplan;

import java.util.UUID;

/** A post went to the client for approval (now REVIEW); for the cabinet people's Telegram. */
public record PostAwaitingClientEvent(UUID tenantId, UUID postId) {
}
