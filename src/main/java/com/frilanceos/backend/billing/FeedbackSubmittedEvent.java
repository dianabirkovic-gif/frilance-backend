package com.frilanceos.backend.billing;

import java.util.UUID;

/**
 * A review was saved, from the site's «Тариф» page or from the Telegram bot.
 * The notifications module passes it on to the site's owners.
 */
public record FeedbackSubmittedEvent(UUID userId, UUID tenantId, String text, Source source, boolean bonusGranted) {

    public enum Source { SITE, TELEGRAM }
}
