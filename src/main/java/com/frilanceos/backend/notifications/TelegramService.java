package com.frilanceos.backend.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Connecting a person's Telegram: «Підключити Telegram» makes a one-time
 * code and a t.me link; the person taps Start, Telegram sends the bot
 * "/start CODE", and the webhook ties that chat to the account.
 */
@Service
public class TelegramService {

    private static final Logger log = LoggerFactory.getLogger(TelegramService.class);
    static final Duration LINK_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    static final String CONNECTED_TEXT = "Готово! Telegram підключено до Freelance OS. Сюди приходитимуть повідомлення,"
            + " коли клієнт погодить пост або попросить правки.\n\nЩоб вимкнути, надішли /stop"
            + " або натисни «Відключити» в Налаштуваннях на сайті.";
    static final String EXPIRED_TEXT = "Це посилання вже не діє. Відкрий Налаштування у Freelance OS"
            + " і натисни «Підключити Telegram» ще раз.";
    static final String HELLO_TEXT = "Це бот Freelance OS. Щоб отримувати сповіщення, відкрий Налаштування на сайті"
            + " й натисни «Підключити Telegram».";
    static final String STOPPED_TEXT = "Сповіщення вимкнено. Увімкнути знову можна в Налаштуваннях на сайті.";

    public record TelegramStatus(boolean available, boolean connected) {
    }

    public record TelegramLink(String url) {
    }

    private final UserAccountRepository userAccountRepository;
    private final TelegramClient telegram;
    private final Clock clock;

    public TelegramService(UserAccountRepository userAccountRepository, TelegramClient telegram) {
        this.userAccountRepository = userAccountRepository;
        this.telegram = telegram;
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public TelegramStatus status(SecurityUser currentUser) {
        UserAccount account = accountOf(currentUser);
        return new TelegramStatus(available(), account.getTelegramChatId() != null);
    }

    @Transactional
    public TelegramLink startLink(SecurityUser currentUser) {
        if (!available()) {
            throw ApiException.conflict("Telegram is not set up on this server").withCode("TELEGRAM_NOT_CONFIGURED");
        }
        UserAccount account = accountOf(currentUser);
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        account.startTelegramLink(code, Instant.now(clock).plus(LINK_TTL));
        return new TelegramLink("https://t.me/" + telegram.botUsername() + "?start=" + code);
    }

    @Transactional
    public TelegramStatus disconnect(SecurityUser currentUser) {
        UserAccount account = accountOf(currentUser);
        account.disconnectTelegram();
        return new TelegramStatus(available(), false);
    }

    /**
     * One update from Telegram. Only private text messages matter: /start with
     * a code connects, /stop disconnects every account on that chat, anything
     * else gets a short hint. Never throws, so Telegram never retries a bad update.
     */
    @Transactional
    public void handleUpdate(JsonNode update) {
        JsonNode message = update.path("message");
        JsonNode chat = message.path("chat");
        if (!chat.path("id").canConvertToLong() || !"private".equals(chat.path("type").asText())) {
            return;
        }
        long chatId = chat.path("id").asLong();
        String text = message.path("text").asText("").trim();
        String reply;
        if (text.startsWith("/start")) {
            String code = text.substring("/start".length()).trim();
            reply = code.isEmpty() ? HELLO_TEXT : connect(code, chatId);
        } else if (text.startsWith("/stop")) {
            List<UserAccount> accounts = userAccountRepository.findByTelegramChatId(chatId);
            accounts.forEach(UserAccount::disconnectTelegram);
            reply = STOPPED_TEXT;
        } else {
            reply = HELLO_TEXT;
        }
        try {
            telegram.sendMessage(chatId, reply);
        } catch (RuntimeException e) {
            log.warn("Telegram reply failed: {}", e.getClass().getSimpleName());
        }
    }

    private String connect(String code, long chatId) {
        if (code.length() > 64) {
            return EXPIRED_TEXT;
        }
        return userAccountRepository.findByTelegramLinkCode(code)
                .filter(account -> account.getTelegramLinkExpiresAt() != null
                        && account.getTelegramLinkExpiresAt().isAfter(Instant.now(clock)))
                .map(account -> {
                    account.connectTelegram(chatId);
                    return CONNECTED_TEXT;
                })
                .orElse(EXPIRED_TEXT);
    }

    private boolean available() {
        return telegram.isConfigured() && !telegram.botUsername().isEmpty();
    }

    private UserAccount accountOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }
}
