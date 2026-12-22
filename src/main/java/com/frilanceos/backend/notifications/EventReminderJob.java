package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientAssignee;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.ledger.EventKind;
import com.frilanceos.backend.ledger.EventLogEntry;
import com.frilanceos.backend.ledger.EventLogEntryRepository;
import com.frilanceos.backend.ledger.EventTag;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A Telegram reminder an hour before an event someone added by hand (Zoom, a shoot, a meeting).
 * It goes to the people who see that event in «На сьогодні»: for an event tied to a client, the
 * owner, whoever sees all clients and the people staffed on that client; for one without a client,
 * the whole team. Each person can switch these off in Налаштування.
 *
 * <p>Every five minutes the job takes the events that start within the hour and were not reminded
 * about yet, marks them, then sends. An event added less than an hour ahead is reminded about at
 * the next run. The read goes across tenants on purpose; each message is built within one.
 */
@Component
public class EventReminderJob {

    private static final Logger log = LoggerFactory.getLogger(EventReminderJob.class);
    static final Duration REMIND_BEFORE = Duration.ofHours(1);
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    record Notice(long chatId, String text) {
    }

    private final EventLogEntryRepository eventRepository;
    private final UserAccountRepository userAccountRepository;
    private final ClientAssigneeRepository assigneeRepository;
    private final ClientRepository clientRepository;
    private final TelegramClient telegram;
    private final TransactionTemplate transaction;

    public EventReminderJob(EventLogEntryRepository eventRepository, UserAccountRepository userAccountRepository,
                            ClientAssigneeRepository assigneeRepository, ClientRepository clientRepository,
                            TelegramClient telegram, PlatformTransactionManager transactionManager) {
        this.eventRepository = eventRepository;
        this.userAccountRepository = userAccountRepository;
        this.assigneeRepository = assigneeRepository;
        this.clientRepository = clientRepository;
        this.telegram = telegram;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(cron = "${app.telegram.event-reminder-cron:0 */5 * * * *}")
    public void remindUpcoming() {
        int sent = sendDue(Instant.now());
        if (sent > 0) {
            log.info("Event reminders: {} Telegram message(s) sent", sent);
        }
    }

    /** Reminds about the events starting within the hour after {@code now}; returns how many messages went out. */
    public int sendDue(Instant now) {
        if (!telegram.isConfigured()) {
            return 0;
        }
        List<Notice> notices = transaction.execute(status -> {
            List<Notice> result = new ArrayList<>();
            for (EventLogEntry event : eventRepository.findByTagAndRemindedAtIsNullAndOccurredAtBetweenOrderByOccurredAtAsc(
                    EventTag.EVENT, now, now.plus(REMIND_BEFORE))) {
                event.markReminded(now);
                String clientName = event.getClientId() == null ? null : clientRepository.findById(event.getClientId())
                        .filter(client -> client.getOwnerId().equals(event.getOwnerId()))
                        .map(Client::getName)
                        .orElse(null);
                String text = messageFor(event, clientName, now);
                recipientChats(event).forEach(chatId -> result.add(new Notice(chatId, text)));
            }
            return result;
        });
        int sent = 0;
        for (Notice notice : notices == null ? List.<Notice>of() : notices) {
            try {
                telegram.sendMessage(notice.chatId(), notice.text());
                sent++;
            } catch (RuntimeException e) {
                // Class name only: the exception text can carry the bot token in its URL.
                log.warn("Event reminder failed: {}", e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    List<Long> recipientChats(EventLogEntry event) {
        UUID tenantId = event.getOwnerId();
        Set<UUID> staffed = event.getClientId() == null ? Set.of()
                : assigneeRepository.findByOwnerIdAndClientId(tenantId, event.getClientId()).stream()
                        .map(ClientAssignee::getUserId)
                        .collect(Collectors.toSet());
        return Stream.concat(userAccountRepository.findById(tenantId).stream(),
                        userAccountRepository.findByAgencyOwnerId(tenantId).stream())
                .filter(account -> account.getTelegramChatId() != null)
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .filter(UserAccount::isTgEventReminders)
                .filter(account -> event.getClientId() == null
                        || account.getId().equals(tenantId)
                        || RoleAccessPolicy.forRole(account.getRole()).allClients()
                        || staffed.contains(account.getId()))
                .map(UserAccount::getTelegramChatId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    static String messageFor(EventLogEntry event, String clientName, Instant now) {
        long minutes = Math.max(0, Duration.between(now, event.getOccurredAt()).toMinutes());
        String soon = minutes >= 50 ? "Через годину" : minutes <= 1 ? "Зараз" : "Через " + minutes + " хв";
        StringBuilder text = new StringBuilder("⏰ ").append(soon).append(": ")
                .append(kindLabel(event.getKind())).append(" «")
                .append(event.getDescription() == null ? "" : event.getDescription().strip()).append("»\n")
                .append(TIME.format(event.getOccurredAt().atZone(KYIV)));
        if (clientName != null && !clientName.isBlank()) {
            text.append(" · ").append(clientName);
        }
        return text.toString();
    }

    private static String kindLabel(EventKind kind) {
        if (kind == null) {
            return "Подія";
        }
        return switch (kind) {
            case ZOOM -> "Zoom";
            case SHOOT -> "Зйомка";
            case MEETING -> "Зустріч";
            case OTHER -> "Подія";
        };
    }
}
