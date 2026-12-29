package com.frilanceos.backend.notifications;

/** The one call this product makes to Telegram, behind an interface so tests never reach the network. */
public interface TelegramClient {

    /** Whether a bot token is configured. Without one nothing is sent and «Підключити Telegram» is off. */
    boolean isConfigured();

    /** The bot's username without the @, or an empty string. */
    String botUsername();

    /**
     * The bot's numeric id, the part of the token before the colon (Telegram makes it public, it
     * is no secret), or an empty string. A new bot has a new id; a renamed one keeps it.
     */
    default String botId() {
        return "";
    }

    /** Sends plain text (no markup, so a client's comment can never break or inject formatting). */
    void sendMessage(long chatId, String text);
}
