package com.frilanceos.backend.contentplan;

import java.time.LocalDate;
import java.util.UUID;

/** What a team member did with a post, for the owner's Telegram (after the change is saved). */
public final class TeamActivityEvents {

    private TeamActivityEvents() {
    }

    public enum Kind { CREATED, SENT_TO_CLIENT, PUBLISHED }

    public record PostActivity(UUID tenantId, UUID postId, Kind kind, PostType type, String title, UUID clientId,
                               String clientName, LocalDate date, UUID actorId, String actorName) {
    }
}
