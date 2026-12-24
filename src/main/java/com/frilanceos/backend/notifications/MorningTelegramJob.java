package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ProjectAudience;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.dashboard.DashboardService;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.TodayItemDto;
import com.frilanceos.backend.finance.FinanceEntry;
import com.frilanceos.backend.finance.FinanceEntryRepository;
import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.finance.PaymentReminderJob;
import com.frilanceos.backend.finance.PaymentReminderService;
import com.frilanceos.backend.finance.PaymentStatus;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The 9:00 messages in Telegram, for everyone who connected the bot:
 * <ul>
 *   <li>to the owner: which client invoices are due today and which are overdue — the same
 *       invoices as the morning mail ({@link PaymentReminderJob}), so an old debt comes back once
 *       a week, not every morning;</li>
 *   <li>to each person: their plan of the day — events, posts to publish, posts the client still
 *       has to approve, open client requests and ad tasks. It is the «На сьогодні» list of the
 *       Overview for that person, so it shows exactly what they may see there.</li>
 * </ul>
 * Each can be switched off in Налаштування. Nothing is sent when there is nothing to say, and
 * nothing is stored about what was sent: a missed run loses one morning, never sends twice.
 *
 * <p>The account and invoice reads here go across tenants on purpose, like the morning mail's:
 * every message is then built inside one tenant, for one person.
 */
@Component
public class MorningTelegramJob {

    private static final Logger log = LoggerFactory.getLogger(MorningTelegramJob.class);
    private static final Locale UK = Locale.forLanguageTag("uk-UA");
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd.MM");
    static final int SECTION_LIMIT = 8;

    private final UserAccountRepository userAccountRepository;
    private final FinanceEntryRepository financeEntryRepository;
    private final AccessService accessService;
    private final DashboardService dashboardService;
    private final ProjectAudience audience;
    private final TelegramClient telegram;
    private final com.frilanceos.backend.finance.TaxService taxService;
    private final String publicUrl;
    private final Clock clock;

    public MorningTelegramJob(UserAccountRepository userAccountRepository,
                              FinanceEntryRepository financeEntryRepository, AccessService accessService,
                              DashboardService dashboardService, ProjectAudience audience, TelegramClient telegram,
                              com.frilanceos.backend.finance.TaxService taxService,
                              @Value("${app.public-url:}") String publicUrl,
                              @Value("${app.finance.reminder-zone:Europe/Kyiv}") String zone) {
        this.taxService = taxService;
        this.userAccountRepository = userAccountRepository;
        this.financeEntryRepository = financeEntryRepository;
        this.accessService = accessService;
        this.dashboardService = dashboardService;
        this.audience = audience;
        this.telegram = telegram;
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
        this.clock = Clock.system(ZoneId.of(zone));
    }

    @Scheduled(cron = "${app.telegram.morning-cron:0 0 9 * * *}", zone = "${app.finance.reminder-zone:Europe/Kyiv}")
    public void sendMorning() {
        int sent = sendFor(LocalDate.now(clock));
        if (sent > 0) {
            log.info("Morning Telegram: {} message(s) sent", sent);
        }
    }

    /** Sends today's messages; returns how many went out. Separate from the schedule so tests can pick the day. */
    public int sendFor(LocalDate today) {
        if (!telegram.isConfigured()) {
            return 0;
        }
        List<UserAccount> people = userAccountRepository.findByTelegramChatIdIsNotNull().stream()
                .filter(person -> person.getStatus() == UserStatus.ACTIVE)
                .toList();
        if (people.isEmpty()) {
            return 0;
        }
        Map<UUID, List<FinanceEntry>> invoices = people.stream().anyMatch(this::wantsPayments)
                ? financeEntryRepository.findByTypeAndPaymentStatusAndDueDateIn(FinanceEntryType.INCOME,
                                PaymentStatus.PENDING, PaymentReminderJob.reminderDueDates(today))
                        .stream()
                        .collect(Collectors.groupingBy(FinanceEntry::getOwnerId))
                : Map.of();

        int sent = 0;
        for (UserAccount person : people) {
            List<String> messages = new ArrayList<>();
            try {
                if (wantsPayments(person)
                        && !accessService.disabledSectionsOf(person.getId()).contains(AppSection.FINANCE)) {
                    List<FinanceEntry> due = invoices.getOrDefault(person.getId(), List.of());
                    if (!due.isEmpty()) {
                        messages.add(paymentsText(due, today));
                    }
                    String tax = taxService.reminderFor(person, today);
                    if (tax != null) {
                        messages.add(tax);
                    }
                }
                if (person.isTgMorningPlan()) {
                    String plan = planText(planFor(person, today), today);
                    if (plan != null) {
                        messages.add(plan);
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Morning Telegram for one person could not be built: {}", e.getClass().getSimpleName());
                continue;
            }
            for (String message : messages) {
                try {
                    telegram.sendMessage(person.getTelegramChatId(), message);
                    sent++;
                } catch (RuntimeException e) {
                    // Class name only: the exception text can carry the bot token in its URL.
                    log.warn("Morning Telegram failed: {}", e.getClass().getSimpleName());
                }
            }
        }
        return sent;
    }

    /** The owner (or a freelancer, who owns their own account) who kept the payments notice on. */
    private boolean wantsPayments(UserAccount person) {
        return person.getId().equals(person.tenantId()) && person.isTgPayments();
    }

    private List<TodayItemDto> planFor(UserAccount person, LocalDate today) {
        SecurityUser asPerson = new SecurityUser(person.getId(), person.tenantId(), person.getRole());
        TenantContext.set(person.tenantId(), person.getId());
        try {
            return dashboardService.todayFor(asPerson, today, audience.clientsOf(person));
        } finally {
            TenantContext.clear();
        }
    }

    // ---- Texts ----

    String paymentsText(List<FinanceEntry> entries, LocalDate today) {
        List<FinanceEntry> sorted = entries.stream()
                .sorted(Comparator.comparing(FinanceEntry::getDueDate)
                        .thenComparing(entry -> entry.getClientName() == null ? "" : entry.getClientName()))
                .toList();
        List<FinanceEntry> overdue = sorted.stream().filter(entry -> entry.isOverdue(today)).toList();
        List<FinanceEntry> dueToday = sorted.stream().filter(entry -> !entry.isOverdue(today)).toList();
        StringBuilder text = new StringBuilder("💰 Оплати клієнтів на сьогодні\n");
        if (!dueToday.isEmpty()) {
            text.append("\nСьогодні термін оплати:\n");
            dueToday.forEach(entry -> text.append(invoiceLine(entry)).append('\n'));
        }
        if (!overdue.isEmpty()) {
            text.append("\nЩе не оплачено:\n");
            overdue.forEach(entry -> text.append(invoiceLine(entry)).append(", термін був ")
                    .append(SHORT_DATE.format(entry.getDueDate())).append(" (")
                    .append(ChronoUnit.DAYS.between(entry.getDueDate(), today)).append(" дн. тому)\n"));
        }
        text.append("\nНагадати клієнту можна кнопкою «Нагадати клієнту» у Фінансах");
        text.append(publicUrl.isEmpty() ? "." : ": " + publicUrl + "/finance");
        text.append("\nЯкщо оплата вже прийшла, познач рахунок оплаченим.");
        return text.toString();
    }

    private static String invoiceLine(FinanceEntry entry) {
        String who = entry.getClientName() != null && !entry.getClientName().isBlank()
                ? entry.getClientName() + ": " : "";
        return "• " + who + entry.getTitle() + ", "
                + PaymentReminderService.money(entry.getAmount(), entry.getCurrency());
    }

    /**
     * The plan of the day, or null when there is nothing for today. Payments stay out: they are
     * the owner's own message. Tomorrow counts only for a post still waiting on the client, since
     * the client has today to answer.
     */
    String planText(List<TodayItemDto> items, LocalDate today) {
        List<TodayItemDto> events = new ArrayList<>();
        List<TodayItemDto> publications = new ArrayList<>();
        List<TodayItemDto> approvals = new ArrayList<>();
        List<TodayItemDto> checks = new ArrayList<>();
        List<TodayItemDto> requests = new ArrayList<>();
        List<TodayItemDto> adTasks = new ArrayList<>();
        for (TodayItemDto item : items) {
            boolean now = "TODAY".equals(item.when()) || "OVERDUE".equals(item.when());
            switch (item.kind()) {
                case "EVENT" -> {
                    if ("TODAY".equals(item.when())) {
                        events.add(item);
                    }
                }
                case "PUBLICATION" -> {
                    if (now) {
                        publications.add(item);
                    }
                }
                case "APPROVAL" -> approvals.add(item);
                case "CHECK" -> checks.add(item);
                case "CLIENT_REQUEST" -> requests.add(item);
                case "TARGET_TASK" -> {
                    if (now) {
                        adTasks.add(item);
                    }
                }
                default -> {
                }
            }
        }
        if (events.isEmpty() && publications.isEmpty() && approvals.isEmpty() && checks.isEmpty()
                && requests.isEmpty() && adTasks.isEmpty()) {
            return null;
        }
        String weekday = today.getDayOfWeek().getDisplayName(TextStyle.FULL, UK);
        StringBuilder text = new StringBuilder("☀️ План на сьогодні, ").append(weekday).append(", ")
                .append(today.format(DateTimeFormatter.ofPattern("d MMMM", UK))).append('\n');

        section(text, "Події", events, item -> (item.time() != null ? item.time() + " " : "")
                + quoted(item.title()) + clientSuffix(item));
        section(text, "Публікації", publications, item -> clientPrefix(item) + quoted(item.title())
                + ("OVERDUE".equals(item.when()) ? " (мала вийти " + SHORT_DATE.format(item.date()) + ")" : ""));
        section(text, "На перевірку в агенції", checks, item -> clientPrefix(item) + quoted(item.title()));
        section(text, "Чекають погодження клієнта", approvals, item -> clientPrefix(item) + quoted(item.title())
                + " (" + publishWhen(item, today) + ")");
        section(text, "Запити клієнтів", requests, item -> ("URGENT".equals(item.detail()) ? "🔥 " : "")
                + clientPrefix(item) + quoted(item.title()));
        section(text, "Задачі з таргету", adTasks, item -> clientPrefix(item) + quoted(item.title())
                + ("OVERDUE".equals(item.when()) ? " (термін був " + SHORT_DATE.format(item.date()) + ")" : ""));

        if (!publicUrl.isEmpty()) {
            text.append("\nУсе на сайті: ").append(publicUrl).append('/');
        }
        return text.toString();
    }

    private static void section(StringBuilder text, String title, List<TodayItemDto> items,
                                Function<TodayItemDto, String> line) {
        if (items.isEmpty()) {
            return;
        }
        text.append('\n').append(title).append(":\n");
        items.stream().limit(SECTION_LIMIT).forEach(item -> text.append("• ").append(line.apply(item)).append('\n'));
        if (items.size() > SECTION_LIMIT) {
            text.append("• і ще ").append(items.size() - SECTION_LIMIT).append('\n');
        }
    }

    private static String publishWhen(TodayItemDto item, LocalDate today) {
        if (item.date().isBefore(today)) {
            return "публікація була " + SHORT_DATE.format(item.date());
        }
        return item.date().isEqual(today) ? "публікація сьогодні" : "публікація завтра";
    }

    private static String quoted(String title) {
        return "«" + (title == null ? "" : title.strip()) + "»";
    }

    private static String clientPrefix(TodayItemDto item) {
        return item.clientName() == null || item.clientName().isBlank() ? "" : item.clientName() + ": ";
    }

    private static String clientSuffix(TodayItemDto item) {
        return item.clientName() == null || item.clientName().isBlank() ? "" : " · " + item.clientName();
    }
}
