package com.frilanceos.backend.finance;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The owner's morning mail about client invoices: what is due today, what
 * became overdue yesterday, and — once a week — what is still overdue. A
 * daily list of the same old debts would teach the owner to ignore it, so an
 * invoice comes back only every seventh day, for twelve weeks.
 *
 * <p>Nothing is stored about what was sent: which invoices go in today's mail
 * follows from their due dates alone, so a missed run (a restart at 9:00)
 * loses one morning, never sends twice.
 */
@Component
public class PaymentReminderJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReminderJob.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    static final int WEEKS_TO_REPEAT = 12;

    private final FinanceEntryRepository financeEntryRepository;
    private final UserAccountRepository userAccountRepository;
    private final AccessService accessService;
    private final OutgoingMail outgoingMail;
    private final String publicUrl;
    private final ZoneId zone;
    private final Clock clock;

    public PaymentReminderJob(FinanceEntryRepository financeEntryRepository,
                              UserAccountRepository userAccountRepository, AccessService accessService,
                              OutgoingMail outgoingMail, @Value("${app.public-url:}") String publicUrl,
                              @Value("${app.finance.reminder-zone:Europe/Kyiv}") String zone) {
        this.financeEntryRepository = financeEntryRepository;
        this.userAccountRepository = userAccountRepository;
        this.accessService = accessService;
        this.outgoingMail = outgoingMail;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.zone = ZoneId.of(zone);
        this.clock = Clock.system(this.zone);
    }

    @Scheduled(cron = "${app.finance.reminder-cron:0 0 9 * * *}", zone = "${app.finance.reminder-zone:Europe/Kyiv}")
    public void sendMorningReminders() {
        int sent = sendFor(LocalDate.now(clock));
        if (sent > 0) {
            log.info("Payment reminders: {} morning mail(s) sent", sent);
        }
    }

    /** The days whose invoices go into today's mail: due today, due yesterday, and every week after. */
    public static List<LocalDate> reminderDueDates(LocalDate today) {
        List<LocalDate> days = new ArrayList<>();
        days.add(today);
        days.add(today.minusDays(1));
        for (int week = 1; week <= WEEKS_TO_REPEAT; week++) {
            days.add(today.minusWeeks(week));
        }
        return days;
    }

    /** Sends today's mails; returns how many went out. Separate from the schedule so tests can pick the day. */
    @Transactional(readOnly = true)
    public int sendFor(LocalDate today) {
        Map<UUID, List<FinanceEntry>> byTenant = financeEntryRepository
                .findByTypeAndPaymentStatusAndDueDateIn(FinanceEntryType.INCOME, PaymentStatus.PENDING,
                        reminderDueDates(today))
                .stream()
                .collect(Collectors.groupingBy(FinanceEntry::getOwnerId, LinkedHashMap::new, Collectors.toList()));
        int sent = 0;
        for (Map.Entry<UUID, List<FinanceEntry>> tenant : byTenant.entrySet()) {
            UserAccount owner = userAccountRepository.findById(tenant.getKey()).orElse(null);
            if (owner == null || owner.getStatus() != UserStatus.ACTIVE || !owner.isPaymentReminderEmails()
                    || owner.getEmail() == null
                    || accessService.disabledSectionsOf(tenant.getKey()).contains(AppSection.FINANCE)) {
                continue;
            }
            try {
                outgoingMail.send(owner.getEmail(), subjectFor(tenant.getValue(), today),
                        bodyFor(tenant.getValue(), today));
                sent++;
            } catch (RuntimeException e) {
                log.warn("Payment reminder for tenant {} failed: {}", tenant.getKey(), e.getMessage());
            }
        }
        return sent;
    }

    static String subjectFor(List<FinanceEntry> entries, LocalDate today) {
        long overdue = entries.stream().filter(entry -> entry.isOverdue(today)).count();
        if (overdue == 0) {
            return "Сьогодні термін оплати: " + entries.size() + " " + invoices(entries.size());
        }
        return "Прострочені оплати клієнтів: " + overdue + " " + invoices(overdue);
    }

    String bodyFor(List<FinanceEntry> entries, LocalDate today) {
        List<FinanceEntry> sorted = entries.stream()
                .sorted(Comparator.comparing(FinanceEntry::getDueDate)
                        .thenComparing(entry -> entry.getClientName() == null ? "" : entry.getClientName()))
                .toList();
        StringBuilder body = new StringBuilder("Добрий ранок!\n\n");
        List<FinanceEntry> dueToday = sorted.stream().filter(entry -> !entry.isOverdue(today)).toList();
        List<FinanceEntry> overdue = sorted.stream().filter(entry -> entry.isOverdue(today)).toList();
        if (!overdue.isEmpty()) {
            body.append("Ще не оплачено:\n");
            overdue.forEach(entry -> body.append(line(entry)).append(", термін був ")
                    .append(DATE.format(entry.getDueDate())).append(" (")
                    .append(ChronoUnit.DAYS.between(entry.getDueDate(), today)).append(" дн. тому)\n"));
            body.append('\n');
        }
        if (!dueToday.isEmpty()) {
            body.append("Сьогодні термін оплати:\n");
            dueToday.forEach(entry -> body.append(line(entry)).append('\n'));
            body.append('\n');
        }
        body.append("Клієнту можна надіслати нагадування кнопкою «Нагадати клієнту» у фінансах");
        body.append(publicUrl.isBlank() ? "." : ": " + publicUrl + "/finance");
        body.append("\n\nЯкщо оплата вже прийшла, познач рахунок оплаченим, і він зникне з цих листів.\n");
        body.append("Вимкнути ці листи можна в налаштуваннях.\n");
        return body.toString();
    }

    private static String line(FinanceEntry entry) {
        String who = entry.getClientName() != null ? entry.getClientName() + ": " : "";
        return "• " + who + entry.getTitle() + ", "
                + PaymentReminderService.money(entry.getAmount(), entry.getCurrency());
    }

    private static String invoices(long count) {
        long lastTwo = count % 100;
        long last = count % 10;
        if (lastTwo >= 11 && lastTwo <= 14) {
            return "рахунків";
        }
        if (last == 1) {
            return "рахунок";
        }
        return last >= 2 && last <= 4 ? "рахунки" : "рахунків";
    }
}
