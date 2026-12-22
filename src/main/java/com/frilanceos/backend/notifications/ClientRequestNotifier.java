package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ClientAssignee;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clientwork.ClientRequestEvent;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashSet;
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
 * Tells the team in Telegram that a client sent «Новий запит» from their cabinet: the account
 * owner and the people staffed on that client, if they connected Telegram, are still active and
 * can see clients. Sent after the request is saved, off the request thread.
 */
@Component
public class ClientRequestNotifier {

    private static final Logger log = LoggerFactory.getLogger(ClientRequestNotifier.class);
    private static final int DETAILS_LIMIT = 1500;

    private final UserAccountRepository userAccountRepository;
    private final ClientAssigneeRepository assigneeRepository;
    private final TelegramClient telegram;
    private final String publicUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ClientRequestNotifier(UserAccountRepository userAccountRepository,
                                 ClientAssigneeRepository assigneeRepository,
                                 TelegramClient telegram,
                                 @Value("${app.public-url:}") String publicUrl) {
        this.userAccountRepository = userAccountRepository;
        this.assigneeRepository = assigneeRepository;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onClientRequest(ClientRequestEvent event) {
        if (!telegram.isConfigured()) {
            return;
        }
        List<Long> chats = recipientChats(event);
        if (chats.isEmpty()) {
            return;
        }
        String text = messageFor(event);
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

    List<Long> recipientChats(ClientRequestEvent event) {
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(event.tenantId());
        assigneeRepository.findByOwnerIdAndClientId(event.tenantId(), event.clientId()).stream()
                .map(ClientAssignee::getUserId)
                .forEach(ids::add);
        return userAccountRepository.findAllById(ids).stream()
                .filter(account -> account.getTelegramChatId() != null)
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .filter(account -> account.getId().equals(event.tenantId())
                        || (event.tenantId().equals(account.getAgencyOwnerId())
                            && account.getAccess().canView(AppSection.CLIENTS)))
                .map(UserAccount::getTelegramChatId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    String messageFor(ClientRequestEvent event) {
        StringBuilder text = new StringBuilder();
        text.append(event.urgent() ? "🔥 Терміновий запит" : "📩 Новий запит")
                .append(" від клієнта «").append(event.clientName()).append("»")
                .append(event.by() == null || event.by().isBlank() ? "" : " (" + event.by() + ")")
                .append(":\n\n«")
                .append(event.title()).append('»');
        if (event.details() != null && !event.details().isBlank()) {
            String details = event.details().trim();
            if (details.length() > DETAILS_LIMIT) {
                details = details.substring(0, DETAILS_LIMIT) + "…";
            }
            text.append("\n\n").append(details);
        }
        if (!publicUrl.isEmpty()) {
            text.append("\n\nКлієнти: ").append(publicUrl).append("/clients");
        }
        return text.toString();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
