package com.frilanceos.backend.notifications;

import com.frilanceos.backend.portal.ClientPortalLink;
import com.frilanceos.backend.portal.ClientPortalLinkRepository;
import com.frilanceos.backend.portal.PortalTelegramService;

import com.fasterxml.jackson.databind.JsonNode;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.billing.SubscriptionService;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Vedy bot. Connecting a person's Telegram: «Підключити Telegram»
 * makes a one-time code and a t.me link; the person taps Start, Telegram sends
 * the bot "/start CODE", and the webhook ties that chat to the account.
 *
 * <p>Reviews: a connected person sends /feedback (with the review in the same
 * message, or in the next one within half an hour). It is the same review as
 * on the «Тариф» page, with the same one-time bonus.
 */
@Service
public class TelegramService {

    private static final Logger log = LoggerFactory.getLogger(TelegramService.class);
    static final Duration LINK_TTL = Duration.ofMinutes(30);
    static final Duration FEEDBACK_WINDOW = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    static final String CONNECTED_TEXT = "Готово! Telegram підключено до Vedy. Сюди приходитимуть відповіді"
            + " клієнтів і їхні запити, план на день о 9:00 і нагадування за годину до подій."
            + "\n\nЩо саме надсилати, можна вибрати в Налаштуваннях на сайті. Щоб вимкнути все, надішли /stop.";
    static final String EXPIRED_TEXT = "Це посилання вже не діє. Відкрий Налаштування у Vedy"
            + " і натисни «Підключити Telegram» ще раз.";
    static final String HELLO_TEXT = "Це бот Vedy. Щоб отримувати сповіщення й залишити відгук,"
            + " відкрий Налаштування на сайті й натисни «Підключити Telegram».";
    static final String HELLO_CONNECTED_TEXT = "Telegram підключено, сюди приходять сповіщення з Vedy."
            + "\n\n/feedback — залишити відгук про Vedy\n/stop — вимкнути сповіщення";
    static final String FEEDBACK_ASK_TEXT = "Напиши відгук одним повідомленням: що подобається, що заважає, чого бракує."
            + " Підійде будь-який чесний відгук, і похвала, і критика.";
    static final String FEEDBACK_NOT_CONNECTED_TEXT = "Щоб ми зарахували відгук до твого акаунта, спершу відкрий"
            + " Налаштування на сайті Vedy і натисни «Підключити Telegram». Потім надішли /feedback.";
    static final String FEEDBACK_THANKS_TEXT = "Дякуємо за відгук! Ми його прочитаємо.";
    static final String FEEDBACK_TOO_SHORT_TEXT = "Напиши, будь ласка, трохи докладніше: хоча б 20 символів."
            + " Надішли відгук ще раз наступним повідомленням.";
    static final String FEEDBACK_LIMIT_TEXT = "Сьогодні відгуків уже забагато. Спробуй, будь ласка, завтра.";
    static final String CLIENT_CONNECTED_TEXT = "Готово! Сюди приходитимуть сповіщення з вашого кабінету:"
            + " новий контент на погодження, нагадування і виконані запити. Вимкнути можна в кабінеті або командою /stop.";
    static final String CLIENT_HELLO_TEXT = "Сюди приходять сповіщення з вашого кабінету у Vedy. Вимкнути: /stop.";
    static final String STOPPED_TEXT = "Сповіщення вимкнено. Увімкнути знову можна в Налаштуваннях на сайті.";

    /**
     * {@code botUrl}: the bot's t.me page, for the review hint on «Тариф»; null until the bot is set up.
     * The three switches are which Telegram messages this person gets besides the clients' answers:
     * the 9:00 plan of the day, the reminder an hour before an event, and — the owner only, null for
     * everyone else — the 9:00 notice about client payments. {@code allClients} (owner only, null
     * for everyone else): notices about every client, or only those she is on the team of.
     * {@code teamActivity} (owner only): what the team does with posts (new, sent to the client, published).
     */
    public record TelegramStatus(boolean available, boolean connected, String botUrl, boolean morningPlan,
                                 boolean eventReminders, Boolean payments, Boolean allClients,
                                 Boolean teamActivity) {
    }

    /**
     * What «Сповіщення в Telegram» saves; {@code payments} and {@code allClients} (every client, or
     * only those the owner is on) are the owner's alone and ignored for anyone else, or when absent.
     */
    public record TelegramNotices(boolean morningPlan, boolean eventReminders, Boolean payments, Boolean allClients,
                                  Boolean teamActivity) {
    }

    public record TelegramLink(String url) {
    }

    private final UserAccountRepository userAccountRepository;
    private final ClientPortalLinkRepository portalLinkRepository;
    private final TelegramClient telegram;
    private final SubscriptionService subscriptionService;
    private final Clock clock;

    public TelegramService(UserAccountRepository userAccountRepository, ClientPortalLinkRepository portalLinkRepository,
                           TelegramClient telegram, SubscriptionService subscriptionService) {
        this.userAccountRepository = userAccountRepository;
        this.portalLinkRepository = portalLinkRepository;
        this.telegram = telegram;
        this.subscriptionService = subscriptionService;
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public TelegramStatus status(SecurityUser currentUser) {
        return statusOf(accountOf(currentUser));
    }

    @Transactional
    public TelegramStatus updateNotices(SecurityUser currentUser, TelegramNotices request) {
        UserAccount account = accountOf(currentUser);
        boolean payments = ownsAccount(account) && request.payments() != null
                ? request.payments() : account.isTgPayments();
        account.updateTelegramNotices(request.morningPlan(), request.eventReminders(), payments);
        if (ownsAccount(account) && request.allClients() != null) {
            account.setTgAllClients(request.allClients());
        }
        if (ownsAccount(account) && request.teamActivity() != null) {
            account.setTgTeamActivity(request.teamActivity());
        }
        return statusOf(account);
    }

    private TelegramStatus statusOf(UserAccount account) {
        return new TelegramStatus(available(), account.getTelegramChatId() != null, botUrl(),
                account.isTgMorningPlan(), account.isTgEventReminders(),
                ownsAccount(account) ? account.isTgPayments() : null,
                ownsAccount(account) ? account.isTgAllClients() : null,
                ownsAccount(account) ? account.isTgTeamActivity() : null);
    }

    private static boolean ownsAccount(UserAccount account) {
        return account.getId().equals(account.tenantId());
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
        return statusOf(account);
    }

    /**
     * One update from Telegram. Only private text messages matter: /start with
     * a code connects, /stop disconnects every account on that chat, /feedback
     * takes a review, and the message after /feedback is the review; anything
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
        String command = commandOf(text);
        String rest = command == null ? text : text.substring(text.split("\\s", 2)[0].length()).trim();
        String reply;
        if ("/start".equals(command)) {
            reply = rest.isEmpty() ? hello(chatId) : connect(rest, chatId);
        } else if ("/stop".equals(command)) {
            List<UserAccount> accounts = userAccountRepository.findByTelegramChatId(chatId);
            accounts.forEach(UserAccount::disconnectTelegram);
            portalLinkRepository.findByTelegramChatId(chatId).forEach(ClientPortalLink::disconnectTelegram);
            reply = STOPPED_TEXT;
        } else if ("/feedback".equals(command)) {
            reply = feedbackCommand(chatId, rest);
        } else if (command == null && !text.isEmpty()) {
            reply = awaitingFeedback(chatId).map(account -> takeFeedback(account, text)).orElseGet(() -> hello(chatId));
        } else {
            reply = hello(chatId);
        }
        try {
            telegram.sendMessage(chatId, reply);
        } catch (RuntimeException e) {
            log.warn("Telegram reply failed: {}", e.getClass().getSimpleName());
        }
    }

    /** "/feedback@FreelanceOSBot text" → "/feedback"; null when the message is not a command. */
    private static String commandOf(String text) {
        if (!text.startsWith("/")) {
            return null;
        }
        String first = text.split("\\s", 2)[0];
        int at = first.indexOf('@');
        return (at < 0 ? first : first.substring(0, at)).toLowerCase(Locale.ROOT);
    }

    private String hello(long chatId) {
        if (connectedAccount(chatId).isPresent()) {
            return HELLO_CONNECTED_TEXT;
        }
        return portalLinkRepository.findByTelegramChatId(chatId).isEmpty() ? HELLO_TEXT : CLIENT_HELLO_TEXT;
    }

    private String feedbackCommand(long chatId, String review) {
        Optional<UserAccount> account = connectedAccount(chatId);
        if (account.isEmpty()) {
            return FEEDBACK_NOT_CONNECTED_TEXT;
        }
        if (review.isEmpty()) {
            account.get().awaitTelegramFeedback(Instant.now(clock).plus(FEEDBACK_WINDOW));
            return FEEDBACK_ASK_TEXT;
        }
        return takeFeedback(account.get(), review);
    }

    private String takeFeedback(UserAccount account, String review) {
        if (review.strip().length() < 20) {
            account.awaitTelegramFeedback(Instant.now(clock).plus(FEEDBACK_WINDOW));
            return FEEDBACK_TOO_SHORT_TEXT;
        }
        account.awaitTelegramFeedback(null);
        try {
            boolean bonus = subscriptionService.leaveFeedbackFromTelegram(account.tenantId(), account.getId(), review);
            return bonus
                    ? "Дякуємо за відгук! Ми додали " + subscriptionService.reviewBonusDays()
                            + " днів безкоштовного доступу до Vedy."
                    : FEEDBACK_THANKS_TEXT;
        } catch (ApiException e) {
            return "FEEDBACK_LIMIT".equals(e.getCode()) ? FEEDBACK_LIMIT_TEXT : FEEDBACK_TOO_SHORT_TEXT;
        }
    }

    /** The account this chat belongs to; an invited person who never signed in does not count. */
    private Optional<UserAccount> connectedAccount(long chatId) {
        return userAccountRepository.findByTelegramChatId(chatId).stream()
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .findFirst();
    }

    private Optional<UserAccount> awaitingFeedback(long chatId) {
        Instant now = Instant.now(clock);
        return connectedAccount(chatId)
                .filter(account -> account.getTelegramFeedbackUntil() != null
                        && account.getTelegramFeedbackUntil().isAfter(now));
    }

    private String botUrl() {
        return available() ? "https://t.me/" + telegram.botUsername() : null;
    }

    private String connect(String code, long chatId) {
        if (code.length() > 64) {
            return EXPIRED_TEXT;
        }
        if (code.startsWith(PortalTelegramService.CODE_PREFIX)) {
            Optional<ClientPortalLink> link = portalLinkRepository.findByTelegramLinkCode(code)
                    .filter(candidate -> candidate.getTelegramLinkExpiresAt() != null
                            && candidate.getTelegramLinkExpiresAt().isAfter(Instant.now(clock)));
            if (link.isPresent()) {
                link.get().connectTelegram(chatId);
                return CLIENT_CONNECTED_TEXT;
            }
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
