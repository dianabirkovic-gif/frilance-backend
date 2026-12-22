package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ClientAssignee;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import jakarta.annotation.PreDestroy;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
 * Tells the team in Telegram that a client approved a post or asked for
 * changes. It goes to the account owner, the people assigned to that client
 * and the post's author, if they connected Telegram and can still see the
 * content plan. Sent after the client's answer is saved, off the request
 * thread, so a slow Telegram never slows the client's cabinet.
 */
@Component
public class ClientDecisionNotifier {

    private static final Logger log = LoggerFactory.getLogger(ClientDecisionNotifier.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("uk-UA"));
    private static final int COMMENT_LIMIT = 1500;

    private final UserAccountRepository userAccountRepository;
    private final ClientAssigneeRepository assigneeRepository;
    private final TelegramClient telegram;
    private final String publicUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ClientDecisionNotifier(UserAccountRepository userAccountRepository,
                                  ClientAssigneeRepository assigneeRepository,
                                  TelegramClient telegram,
                                  @Value("${app.public-url:}") String publicUrl) {
        this.userAccountRepository = userAccountRepository;
        this.assigneeRepository = assigneeRepository;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onClientDecision(ClientDecisionEvent event) {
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

    List<Long> recipientChats(ClientDecisionEvent event) {
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(event.tenantId());
        assigneeRepository.findByOwnerIdAndClientId(event.tenantId(), event.clientId()).stream()
                .map(ClientAssignee::getUserId)
                .forEach(ids::add);
        if (event.authorId() != null) {
            ids.add(event.authorId());
        }
        return userAccountRepository.findAllById(ids).stream()
                .filter(account -> account.getTelegramChatId() != null)
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .filter(account -> mayReadContent(account, event.tenantId()))
                .map(UserAccount::getTelegramChatId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private static boolean mayReadContent(UserAccount account, UUID tenantId) {
        if (account.getId().equals(tenantId)) {
            return true;
        }
        return tenantId.equals(account.getAgencyOwnerId()) && account.getAccess().canView(AppSection.CONTENT);
    }

    String messageFor(ClientDecisionEvent event) {
        String when = event.postDate() == null ? "" : " (" + DATE.format(event.postDate()) + ")";
        StringBuilder text = new StringBuilder();
        if (event.approved()) {
            text.append("✅ Клієнт «").append(event.clientName()).append("»").append(byOf(event.by()))
                    .append(" погодив пост «")
                    .append(event.postTitle()).append("»").append(when).append('.');
        } else {
            text.append("✏️ Клієнт «").append(event.clientName()).append("»").append(byOf(event.by()))
                    .append(" просить правки до поста «")
                    .append(event.postTitle()).append("»").append(when).append(':');
            String comment = event.comment() == null ? "" : event.comment().trim();
            if (comment.length() > COMMENT_LIMIT) {
                comment = comment.substring(0, COMMENT_LIMIT) + "…";
            }
            text.append("\n\n«").append(comment).append('»');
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

    private static String byOf(String by) {
        return by == null || by.isBlank() ? "" : " (" + by + ")";
    }
}
