package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ClientArchiveCleanup;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once a day: tells each owner in Telegram which archived clients lose their posts and files in a
 * week, then deletes what is 30 days old (Diana, Dec 27). The site shows the same date on the card.
 */
@Component
public class ClientArchiveJob {

    private static final Logger log = LoggerFactory.getLogger(ClientArchiveJob.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");

    private final ClientArchiveCleanup cleanup;
    private final UserAccountRepository userAccountRepository;
    private final TelegramClient telegram;

    public ClientArchiveJob(ClientArchiveCleanup cleanup, UserAccountRepository userAccountRepository,
                            TelegramClient telegram) {
        this.cleanup = cleanup;
        this.userAccountRepository = userAccountRepository;
        this.telegram = telegram;
    }

    @Scheduled(cron = "${app.archive.cleanup-cron:0 0 10 * * *}", zone = "Europe/Kyiv")
    void run() {
        Instant now = Instant.now();
        List<ClientArchiveCleanup.Due> due = cleanup.takeDueForWarning(now);
        Map<UUID, List<ClientArchiveCleanup.Due>> byOwner = due.stream()
                .collect(Collectors.groupingBy(ClientArchiveCleanup.Due::ownerId));
        byOwner.forEach(this::warn);
        int cleared = cleanup.clearExpired(now);
        if (cleared > 0) {
            log.info("Cleared posts and files of {} archived client(s)", cleared);
        }
    }

    private void warn(UUID ownerId, List<ClientArchiveCleanup.Due> clients) {
        if (!telegram.isConfigured()) {
            return;
        }
        userAccountRepository.findById(ownerId)
                .filter(owner -> owner.getStatus() == UserStatus.ACTIVE)
                .map(UserAccount::getTelegramChatId)
                .ifPresent(chatId -> {
                    try {
                        telegram.sendMessage(chatId, text(clients));
                    } catch (RuntimeException e) {
                        // Class name only: the exception text can carry the bot token in its URL.
                        log.warn("Telegram archive warning failed: {}", e.getClass().getSimpleName());
                    }
                });
    }

    static String text(List<ClientArchiveCleanup.Due> clients) {
        StringBuilder text = new StringBuilder("🗂 Через тиждень Vedy видалить пости, фото, відео й файли клієнтів з архіву:\n");
        for (ClientArchiveCleanup.Due client : clients) {
            text.append("• «").append(client.clientName()).append("», ").append(DATE.format(client.deletesOn())).append('\n');
        }
        return text.append("\nЩоб зберегти, скачай потрібне або поверни клієнта з архіву. Записи про оплати лишаться.")
                .toString();
    }
}
