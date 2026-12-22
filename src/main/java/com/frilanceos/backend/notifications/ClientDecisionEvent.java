package com.frilanceos.backend.notifications;

import java.time.LocalDate;
import java.util.UUID;

/** A client answered a post in their cabinet. Published inside the decision's transaction. */
public record ClientDecisionEvent(
        UUID tenantId,
        UUID clientId,
        String clientName,
        UUID postId,
        String postTitle,
        LocalDate postDate,
        UUID authorId,
        boolean approved,
        String comment,
        /** Who on the client's side answered, e.g. "Олена, власник"; null when unknown. */
        String by) {
}
