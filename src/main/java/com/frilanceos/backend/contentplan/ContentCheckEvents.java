package com.frilanceos.backend.contentplan;

import java.util.UUID;

/** What the agency check step tells the notifiers, after the change is saved. */
public final class ContentCheckEvents {

    private ContentCheckEvents() {
    }

    /** Someone sent content to «Перевірка в агенції». */
    public record SentForCheck(UUID tenantId, UUID postId, PostType type, String title, UUID clientId,
                               String clientName, UUID senderId, String senderName) {
    }

    /** A checker approved (it goes to the client) or returned it with a comment. */
    public record Checked(UUID tenantId, UUID postId, PostType type, String title, String clientName,
                          UUID authorId, UUID checkerId, String checkerName, boolean approved, String comment) {
    }
}
