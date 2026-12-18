package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.billing.FeedbackSubmittedEvent;
import com.frilanceos.backend.common.mail.OutgoingMail;
import jakarta.annotation.PreDestroy;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Passes every new review on to the site's owners, the addresses in
 * {@code app.feedback.notify-emails} (server only): by email always, and in
 * Telegram too once that person connected the bot. Sent after the review is
 * saved, off the request thread.
 */
@Component
public class FeedbackNotifier {

    private static final Logger log = LoggerFactory.getLogger(FeedbackNotifier.class);
    static final String SUBJECT = "Новий відгук у Freelance OS";

    private final UserAccountRepository userAccountRepository;
    private final TelegramClient telegram;
    private final OutgoingMail mail;
    private final List<String> notifyEmails;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public FeedbackNotifier(UserAccountRepository userAccountRepository, TelegramClient telegram, OutgoingMail mail,
                            @Value("${app.feedback.notify-emails:}") String notifyEmails) {
        this.userAccountRepository = userAccountRepository;
        this.telegram = telegram;
        this.mail = mail;
        this.notifyEmails = Arrays.stream(notifyEmails == null ? new String[0] : notifyEmails.split(","))
                .map(String::strip)
                .filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onFeedback(FeedbackSubmittedEvent event) {
        if (notifyEmails.isEmpty()) {
            return;
        }
        String text = messageFor(event);
        for (String email : notifyEmails) {
            executor.execute(() -> deliver(email, text));
        }
    }

    private void deliver(String email, String text) {
        try {
            mail.send(email, SUBJECT, text);
        } catch (RuntimeException e) {
            log.warn("Could not email a review notice: {}", e.getClass().getSimpleName());
        }
        if (!telegram.isConfigured()) {
            return;
        }
        userAccountRepository.findFirstByEmailIgnoreCase(email)
                .map(UserAccount::getTelegramChatId)
                .ifPresent(chatId -> {
                    try {
                        telegram.sendMessage(chatId, text);
                    } catch (RuntimeException e) {
                        // Only the class name: Telegram's exceptions can carry the bot token in the URL.
                        log.warn("Could not send a review notice to Telegram: {}", e.getClass().getSimpleName());
                    }
                });
    }

    String messageFor(FeedbackSubmittedEvent event) {
        String who = userAccountRepository.findById(event.userId())
                .map(account -> account.getFullName() + " (" + account.getEmail() + ")")
                .orElse("користувач, якого вже немає");
        String where = event.source() == FeedbackSubmittedEvent.Source.TELEGRAM ? "у Telegram" : "на сайті";
        return "💬 Новий відгук " + where + " від " + who + ":\n\n«" + event.text() + "»"
                + (event.bonusGranted() ? "\n\nЗа нього нараховано бонус до безкоштовного періоду." : "");
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
