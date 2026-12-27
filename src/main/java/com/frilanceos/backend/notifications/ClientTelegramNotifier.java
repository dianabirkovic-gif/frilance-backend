package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.clientwork.RequestDoneEvent;
import com.frilanceos.backend.contentplan.Post;
import com.frilanceos.backend.contentplan.PostAwaitingClientEvent;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.contentplan.PostStatus;
import com.frilanceos.backend.portal.ClientPortalLink;
import com.frilanceos.backend.portal.ClientPortalLinkRepository;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Telegram for the people in a client's cabinet (Diana, Dec 24): a post now waits for their approval,
 * one reminder a day while posts still wait, and their request is done. Only people who connected the
 * bot from their own cabinet link, only what that link may approve, and never while the agency has
 * its content section switched off.
 */
@Component
public class ClientTelegramNotifier {

    private static final Logger log = LoggerFactory.getLogger(ClientTelegramNotifier.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    /** A post that went to the client today gets its own notice; the reminder is for what waits longer. */
    private static final Duration REMIND_AFTER = Duration.ofHours(20);
    private static final int LIST_LIMIT = 5;

    private final ClientPortalLinkRepository linkRepository;
    private final PostRepository postRepository;
    private final AccessService accessService;
    private final TelegramClient telegram;
    private final String publicUrl;
    private final Clock clock;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ClientTelegramNotifier(ClientPortalLinkRepository linkRepository, PostRepository postRepository,
                                  AccessService accessService, TelegramClient telegram,
                                  @Value("${app.public-url:}") String publicUrl) {
        this.linkRepository = linkRepository;
        this.postRepository = postRepository;
        this.accessService = accessService;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
        this.clock = Clock.systemUTC();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW, readOnly = true)
    public void onAwaiting(PostAwaitingClientEvent event) {
        if (!telegram.isConfigured() || contentOff(event.tenantId())) {
            return;
        }
        postRepository.findById(event.postId())
                .filter(post -> post.getStatus() == PostStatus.REVIEW)
                .ifPresent(post -> linkRepository.findByOwnerIdAndClientIdOrderByCreatedAtAsc(event.tenantId(),
                                post.getClientId()).stream()
                        .filter(link -> link.getTelegramChatId() != null && link.canApprove(post.getType()))
                        .forEach(link -> send(link.getTelegramChatId(), awaitingText(post, link))));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW, readOnly = true)
    public void onRequestDone(RequestDoneEvent event) {
        if (!telegram.isConfigured()) {
            return;
        }
        linkRepository.findByOwnerIdAndClientIdOrderByCreatedAtAsc(event.tenantId(), event.clientId()).stream()
                .filter(link -> link.getTelegramChatId() != null)
                .filter(link -> event.linkId() == null ? link.canRequest() : link.getId().equals(event.linkId()))
                .forEach(link -> send(link.getTelegramChatId(), answerText(event, link)));
    }

    /** Once a day: what still waits for this person's approval since before today. */
    @Scheduled(cron = "${app.telegram.client-reminder-cron:0 0 11 * * *}", zone = "${app.finance.reminder-zone:Europe/Kyiv}")
    @Transactional(readOnly = true)
    public void remindDaily() {
        if (!telegram.isConfigured()) {
            return;
        }
        sendReminders(Instant.now(clock));
    }

    void sendReminders(Instant now) {
        Instant before = now.minus(REMIND_AFTER);
        Map<UUID, List<ClientPortalLink>> byTenant = linkRepository.findByTelegramChatIdNotNull().stream()
                .collect(Collectors.groupingBy(ClientPortalLink::getOwnerId));
        byTenant.forEach((tenantId, links) -> {
            if (contentOff(tenantId)) {
                return;
            }
            Set<UUID> clients = links.stream().map(ClientPortalLink::getClientId).collect(Collectors.toSet());
            Map<UUID, List<Post>> waiting = postRepository
                    .findByOwnerIdAndClientIdInAndStatusOrderByScheduledDateAscTitleAsc(tenantId, clients,
                            PostStatus.REVIEW).stream()
                    .filter(post -> post.getReviewSince() == null || post.getReviewSince().isBefore(before))
                    .collect(Collectors.groupingBy(Post::getClientId));
            for (ClientPortalLink link : links) {
                List<Post> mine = waiting.getOrDefault(link.getClientId(), List.of()).stream()
                        .filter(post -> link.canApprove(post.getType()))
                        .toList();
                if (!mine.isEmpty()) {
                    send(link.getTelegramChatId(), reminderText(mine, link));
                }
            }
        });
    }

    String awaitingText(Post post, ClientPortalLink link) {
        StringBuilder text = new StringBuilder("📝 Новий контент на погодження: ")
                .append(ContentCheckNotifier.typeLabel(post.getType())).append(" «").append(post.getTitle()).append("»");
        if (post.getScheduledDate() != null) {
            text.append(" на ").append(DATE.format(post.getScheduledDate()));
        }
        text.append('.');
        appendLink(text, link, "Переглянути й погодити");
        return text.toString();
    }

    String reminderText(List<Post> posts, ClientPortalLink link) {
        StringBuilder text = new StringBuilder("⏳ Чекає на ваше погодження: ").append(posts.size()).append(' ')
                .append(posts.size() == 1 ? "публікація" : posts.size() < 5 ? "публікації" : "публікацій").append('.');
        posts.stream().limit(LIST_LIMIT).forEach(post -> {
            text.append("\n• ").append(ContentCheckNotifier.typeLabel(post.getType())).append(" «")
                    .append(post.getTitle()).append("»");
            if (post.getScheduledDate() != null) {
                text.append(", ").append(DATE.format(post.getScheduledDate()));
            }
        });
        if (posts.size() > LIST_LIMIT) {
            text.append("\n…і ще ").append(posts.size() - LIST_LIMIT);
        }
        appendLink(text, link, "Погодити в кабінеті");
        return text.toString();
    }

    String answerText(RequestDoneEvent event, ClientPortalLink link) {
        if (event.kind() == RequestDoneEvent.Kind.DONE && event.reply() == null) {
            return doneText(event.title(), link);
        }
        StringBuilder text = new StringBuilder(switch (event.kind()) {
            case DONE -> "✅ Ваш запит виконано: «";
            case DECLINED -> "🚫 Агенція не може виконати ваш запит «";
            case REPLY -> "💬 Агенція відповіла на ваш запит «";
        }).append(event.title()).append("»");
        if (event.reply() != null) {
            text.append(":\n\n").append(event.reply());
        } else {
            text.append('.');
        }
        appendLink(text, link, "Кабінет");
        return text.toString();
    }

    String doneText(String title, ClientPortalLink link) {
        StringBuilder text = new StringBuilder("✅ Ваш запит виконано: «").append(title).append("».");
        appendLink(text, link, "Кабінет");
        return text.toString();
    }

    private void appendLink(StringBuilder text, ClientPortalLink link, String label) {
        if (!publicUrl.isEmpty()) {
            text.append("\n\n").append(label).append(": ").append(publicUrl).append("/portal/").append(link.getToken());
        }
    }

    private boolean contentOff(UUID tenantId) {
        return accessService.disabledSectionsOf(tenantId).contains(AppSection.CONTENT);
    }

    private void send(Long chatId, String text) {
        executor.submit(() -> {
            try {
                telegram.sendMessage(chatId, text);
            } catch (RuntimeException e) {
                // Class name only: the exception text can carry the bot token in its URL.
                log.warn("Telegram notice failed: {}", e.getClass().getSimpleName());
            }
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

}
