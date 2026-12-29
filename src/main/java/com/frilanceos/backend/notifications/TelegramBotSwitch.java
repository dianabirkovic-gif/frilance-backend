package com.frilanceos.backend.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * When the server starts with a different Telegram bot than last time (a new token from
 * @BotFather, not a rename), every saved chat is cleared: the new bot may not write to a chat
 * that only ever pressed Start in the old one. People then see «Підключити Telegram» again,
 * instead of a «підключено» that silently gets nothing.
 *
 * The first start after this code arrives has no record yet; then the old bot's id from
 * TELEGRAM_PREVIOUS_BOT_ID (which the server script writes when a new token is entered) counts
 * as the last one, so switching the bot and updating the code in one run still resets the chats.
 */
@Component
public class TelegramBotSwitch {

    static final String KEY = "telegram_bot_id";
    private static final Logger log = LoggerFactory.getLogger(TelegramBotSwitch.class);

    private final TelegramClient telegram;
    private final JdbcTemplate jdbc;
    private final String previousBotId;

    public TelegramBotSwitch(TelegramClient telegram, JdbcTemplate jdbc,
                             @Value("${app.telegram.previous-bot-id:}") String previousBotId) {
        this.telegram = telegram;
        this.jdbc = jdbc;
        this.previousBotId = previousBotId == null ? "" : previousBotId.trim();
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void checkBot() {
        String current = telegram.botId();
        if (current == null || current.isBlank()) {
            return;
        }
        List<String> saved = jdbc.queryForList(
                "SELECT state_value FROM app_state WHERE state_key = ?", String.class, KEY);
        String last = saved.isEmpty() ? previousBotId : saved.get(0);
        if (!last.isEmpty() && !last.equals(current)) {
            int people = jdbc.update("UPDATE user_account SET telegram_chat_id = NULL, telegram_link_code = NULL,"
                    + " telegram_link_expires_at = NULL, telegram_feedback_until = NULL"
                    + " WHERE telegram_chat_id IS NOT NULL OR telegram_link_code IS NOT NULL");
            int clients = jdbc.update("UPDATE client_portal_link SET tg_chat_id = NULL, tg_link_code = NULL,"
                    + " tg_link_expires_at = NULL WHERE tg_chat_id IS NOT NULL OR tg_link_code IS NOT NULL");
            log.info("New Telegram bot: cleared {} team and {} client Telegram connections; they reconnect"
                    + " with «Підключити Telegram»", people, clients);
        }
        if (saved.isEmpty()) {
            jdbc.update("INSERT INTO app_state (state_key, state_value) VALUES (?, ?)", KEY, current);
        } else if (!saved.get(0).equals(current)) {
            jdbc.update("UPDATE app_state SET state_value = ?, updated_at = now() WHERE state_key = ?", current, KEY);
        }
    }
}
