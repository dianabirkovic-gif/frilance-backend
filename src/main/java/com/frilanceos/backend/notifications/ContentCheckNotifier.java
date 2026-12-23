package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ProjectAudience;
import com.frilanceos.backend.contentplan.AgencyCheckService;
import com.frilanceos.backend.contentplan.ContentCheckEvents;
import com.frilanceos.backend.contentplan.PostType;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * «Перевірка в агенції» in Telegram: the checkers of that format who are on that client's project
 * (see {@link ProjectAudience}) hear that content waits for them,
 * and the author hears whether it went on to the client or came back with a comment. Nobody hears
 * about their own action.
 */
@Component
public class ContentCheckNotifier {

    private static final Logger log = LoggerFactory.getLogger(ContentCheckNotifier.class);
    private static final int COMMENT_LIMIT = 1500;

    private final AgencyCheckService agencyCheck;
    private final UserAccountRepository userAccountRepository;
    private final ProjectAudience audience;
    private final TelegramClient telegram;
    private final String publicUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ContentCheckNotifier(AgencyCheckService agencyCheck, UserAccountRepository userAccountRepository,
                                ProjectAudience audience, TelegramClient telegram,
                                @Value("${app.public-url:}") String publicUrl) {
        this.agencyCheck = agencyCheck;
        this.userAccountRepository = userAccountRepository;
        this.audience = audience;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSentForCheck(ContentCheckEvents.SentForCheck event) {
        if (!telegram.isConfigured()) {
            return;
        }
        Set<UUID> staffed = event.clientId() == null ? null : audience.staffedOn(event.tenantId(), event.clientId());
        List<Long> chats = agencyCheck.checkersFor(event.tenantId(), event.type()).stream()
                .filter(account -> !account.getId().equals(event.senderId()))
                .filter(account -> staffed == null || audience.onProject(account, event.tenantId(), staffed))
                .map(UserAccount::getTelegramChatId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        send(chats, sentText(event));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onChecked(ContentCheckEvents.Checked event) {
        if (!telegram.isConfigured() || event.authorId() == null || event.authorId().equals(event.checkerId())) {
            return;
        }
        List<Long> chats = userAccountRepository.findById(event.authorId()).stream()
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .map(UserAccount::getTelegramChatId)
                .filter(Objects::nonNull)
                .toList();
        send(chats, checkedText(event));
    }

    String sentText(ContentCheckEvents.SentForCheck event) {
        StringBuilder text = new StringBuilder("📝 На перевірку: ").append(typeLabel(event.type()))
                .append(" «").append(event.title()).append("»");
        if (event.clientName() != null) {
            text.append(" для «").append(event.clientName()).append("»");
        }
        if (event.senderName() != null && !event.senderName().isBlank()) {
            text.append("\nНадіслав(-ла): ").append(event.senderName());
        }
        appendLink(text);
        return text.toString();
    }

    String checkedText(ContentCheckEvents.Checked event) {
        StringBuilder text = new StringBuilder(event.approved() ? "✅ " : "↩️ ")
                .append(event.checkerName() == null ? "Перевірка" : event.checkerName())
                .append(event.approved() ? " погодив(-ла) " : " повернув(-ла) ")
                .append(typeLabel(event.type()))
                .append(" «").append(event.title()).append("»");
        if (event.clientName() != null) {
            text.append(" для «").append(event.clientName()).append("»");
        }
        text.append(event.approved() ? ". Тепер його бачить клієнт." : ".");
        if (event.comment() != null) {
            String comment = event.comment().length() > COMMENT_LIMIT
                    ? event.comment().substring(0, COMMENT_LIMIT) + "…" : event.comment();
            text.append("\n\n«").append(comment).append('»');
        }
        appendLink(text);
        return text.toString();
    }

    private void appendLink(StringBuilder text) {
        if (!publicUrl.isEmpty()) {
            text.append("\n\nКонтент-план: ").append(publicUrl).append("/content");
        }
    }

    static String typeLabel(PostType type) {
        return switch (type) {
            case REELS -> "Reels";
            case CAROUSEL -> "Карусель";
            case POST -> "Пост";
            case STORIES -> "Stories";
            case TIKTOK -> "TikTok";
        };
    }

    private void send(List<Long> chats, String text) {
        for (Long chatId : chats) {
            executor.submit(() -> {
                try {
                    telegram.sendMessage(chatId, text);
                } catch (RuntimeException e) {
                    // Class name only: the exception text can carry the bot token in its URL.
                    log.warn("Telegram notice failed: {}", e.getClass().getSimpleName());
                }
            });
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
