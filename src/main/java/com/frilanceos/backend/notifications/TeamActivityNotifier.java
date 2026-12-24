package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ProjectAudience;
import com.frilanceos.backend.contentplan.TeamActivityEvents;
import jakarta.annotation.PreDestroy;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The owner hears in Telegram what her team does with posts (Diana, Dec 24: «коли хтось щось
 * робить із дівчат»): a new post, one sent to the client, one published. Text edits stay quiet.
 * Only while «Дії команди» is on, and only for the clients she hears about ({@link ProjectAudience}).
 */
@Component
public class TeamActivityNotifier {

    private static final Logger log = LoggerFactory.getLogger(TeamActivityNotifier.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");

    private final UserAccountRepository userAccountRepository;
    private final ProjectAudience audience;
    private final TelegramClient telegram;
    private final String publicUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public TeamActivityNotifier(UserAccountRepository userAccountRepository, ProjectAudience audience,
                                TelegramClient telegram, @Value("${app.public-url:}") String publicUrl) {
        this.userAccountRepository = userAccountRepository;
        this.audience = audience;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivity(TeamActivityEvents.PostActivity event) {
        if (!telegram.isConfigured() || event.tenantId().equals(event.actorId())) {
            return;
        }
        Optional<Long> chat = userAccountRepository.findById(event.tenantId())
                .filter(owner -> owner.getStatus() == UserStatus.ACTIVE)
                .filter(UserAccount::isTgTeamActivity)
                .filter(owner -> event.clientId() == null || audience.onProject(owner, event.tenantId(),
                        audience.staffedOn(event.tenantId(), event.clientId())))
                .map(UserAccount::getTelegramChatId);
        chat.ifPresent(chatId -> executor.submit(() -> {
            try {
                telegram.sendMessage(chatId, text(event));
            } catch (RuntimeException e) {
                // Class name only: the exception text can carry the bot token in its URL.
                log.warn("Telegram notice failed: {}", e.getClass().getSimpleName());
            }
        }));
    }

    String text(TeamActivityEvents.PostActivity event) {
        String who = event.actorName() == null || event.actorName().isBlank() ? "Хтось із команди" : event.actorName();
        StringBuilder text = new StringBuilder(switch (event.kind()) {
            case CREATED -> "🆕 " + who + " додав(-ла) ";
            case SENT_TO_CLIENT -> "📤 " + who + " надіслав(-ла) клієнту на погодження ";
            case PUBLISHED -> "🚀 " + who + " опублікував(-ла) ";
        });
        text.append(ContentCheckNotifier.typeLabel(event.type()).toLowerCase(java.util.Locale.ROOT)
                        .replace("reels", "Reels").replace("stories", "Stories").replace("tiktok", "TikTok"))
                .append(" «").append(event.title()).append("»");
        if (event.clientName() != null) {
            text.append(" для «").append(event.clientName()).append("»");
        }
        if (event.date() != null && event.kind() != TeamActivityEvents.Kind.PUBLISHED) {
            text.append(" на ").append(DATE.format(event.date()));
        }
        if (!publicUrl.isEmpty()) {
            text.append("\n\nКонтент-план: ").append(publicUrl).append("/content");
        }
        return text.toString();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
