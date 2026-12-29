package com.frilanceos.backend.dashboard;

import com.frilanceos.backend.clients.ClientAssigneeRepository;

import com.frilanceos.backend.clients.ClientAssignee;

import com.frilanceos.backend.contentplan.PostType;
import com.frilanceos.backend.contentplan.AgencyCheckService;
import com.frilanceos.backend.ledger.ManualEventService;
import java.util.Objects;
import com.frilanceos.backend.team.TeamMember;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.MemberAccess;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.clients.RelativeTimeFormatter;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.contentplan.PostStatus;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.AttentionItemDto;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.ContentPlanDayDto;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.FinanceRowDto;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.FinanceSummary;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.LedgerEntryDto;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.Revenue;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.RevenuePoint;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.TeamMemberDto;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.TodayItemDto;
import com.frilanceos.backend.finance.FinanceEntry;
import com.frilanceos.backend.finance.FinanceEntryRepository;
import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.finance.MonthlyGoal;
import com.frilanceos.backend.finance.MonthlyGoalRepository;
import com.frilanceos.backend.finance.PaymentStatus;
import com.frilanceos.backend.ledger.EventLogEntry;
import com.frilanceos.backend.ledger.EventLogEntryRepository;
import com.frilanceos.backend.ledger.EventTag;
import com.frilanceos.backend.targets.TargetTaskRepository;
import com.frilanceos.backend.targets.TargetTaskStatus;
import com.frilanceos.backend.team.TeamMemberRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.time.ZoneId;
import com.frilanceos.backend.clientwork.ClientWorkService;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aggregates the read models behind the Overview screen (dashboard.html).
 * Every query is scoped to {@code TenantContext.currentTenantId()} — see
 * this repo's CLAUDE.md "Tenant isolation" section before adding a query
 * here that doesn't filter by owner id.
 */
@Service
public class DashboardService {

    /** A month of «Реєстр подій»: enough for a busy agency, still one screen to scroll. */
    static final int LEDGER_LIMIT = 100;
    private static final int LEDGER_FETCH = 300;

    private static final Locale UK = Locale.forLanguageTag("uk-UA");
    private static final Map<DayOfWeek, String> WEEKDAY_LABELS = Map.of(
            DayOfWeek.MONDAY, "Пн",
            DayOfWeek.TUESDAY, "Вт",
            DayOfWeek.WEDNESDAY, "Ср",
            DayOfWeek.THURSDAY, "Чт",
            DayOfWeek.FRIDAY, "Пт");

    private final ClientRepository clientRepository;
    private final PostRepository postRepository;
    private final FinanceEntryRepository financeEntryRepository;
    private final MonthlyGoalRepository monthlyGoalRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final EventLogEntryRepository eventLogEntryRepository;
    private final AccessService accessService;
    private final ClientVisibility clientVisibility;
    private final ClientWorkService clientWorkService;
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");
    private final TargetTaskRepository targetTaskRepository;
    private final UserAccountRepository userAccountRepository;
    private final AgencyCheckService agencyCheck;
    private final ClientAssigneeRepository clientAssigneeRepository;
    private final com.frilanceos.backend.finance.TaxService taxService;

    public DashboardService(ClientRepository clientRepository,
                             PostRepository postRepository,
                             FinanceEntryRepository financeEntryRepository,
                             MonthlyGoalRepository monthlyGoalRepository,
                             TeamMemberRepository teamMemberRepository,
                             EventLogEntryRepository eventLogEntryRepository,
                             AccessService accessService,
                             ClientVisibility clientVisibility,
                             TargetTaskRepository targetTaskRepository,
                             ClientWorkService clientWorkService,
                             UserAccountRepository userAccountRepository,
                             AgencyCheckService agencyCheck,
                             ClientAssigneeRepository clientAssigneeRepository,
                             com.frilanceos.backend.finance.TaxService taxService) {
        this.taxService = taxService;
        this.agencyCheck = agencyCheck;
        this.clientAssigneeRepository = clientAssigneeRepository;
        this.clientWorkService = clientWorkService;
        this.userAccountRepository = userAccountRepository;
        this.clientRepository = clientRepository;
        this.postRepository = postRepository;
        this.financeEntryRepository = financeEntryRepository;
        this.monthlyGoalRepository = monthlyGoalRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.eventLogEntryRepository = eventLogEntryRepository;
        this.accessService = accessService;
        this.clientVisibility = clientVisibility;
        this.targetTaskRepository = targetTaskRepository;
    }

    /**
     * Overview is the one screen every member gets, but each panel on it is
     * still drawn from a section the member may not have been granted — so
     * every panel is gated on its own source section, not just the obviously
     * financial one. A panel the member can't see comes back empty (or null,
     * for the revenue hero) rather than 403: the screen is a single response
     * and the rest of it is legitimately theirs.
     *
     * <p>Read the whole matrix once. {@code accessFor} is a primary-key
     * lookup, but calling it per panel would turn one query into five for no
     * added correctness — the grants can't change mid-request.
     */
    @Transactional(readOnly = true)
    public DashboardOverviewResponse getOverview(SecurityUser currentUser) {
        UUID tenantId = TenantContext.currentTenantId();
        LocalDate today = LocalDate.now();

        MemberAccess access = accessService.accessFor(currentUser);
        RoleAccessPolicy.Access roleAccess = RoleAccessPolicy.forRole(currentUser.getRole());
        // The agency's own money — revenue, the finance strip, the amounts on the
        // ledger — belongs to whoever owns the agency. A team member does not get
        // it from the Finance grant here: that grant opens the register on its own
        // screen, while the Overview shows a member only their own pay (below).
        // A tenant that switched Finance off sees no money panels at all.
        boolean canViewAgencyFinance = roleAccess.ownsTenant() && access.canView(AppSection.FINANCE);
        // Owner and project manager balance the team; nobody else sees the load.
        boolean canViewTeam = roleAccess.canViewTeamWorkload();

        return new DashboardOverviewResponse(
                formatDateLabel(today),
                greeting(currentUser),
                canViewAgencyFinance ? buildRevenue(tenantId, today) : null,
                access.canView(AppSection.CLIENTS) ? buildAttentionItems(currentUser) : List.of(),
                access.canView(AppSection.CONTENT) ? buildContentPlanWeek(currentUser, tenantId, today) : List.of(),
                canViewAgencyFinance
                        ? buildFinanceSummary(tenantId, today)
                        : buildPersonalPaySummary(currentUser, tenantId, today),
                canViewTeam ? buildTeamWorkload(tenantId) : List.of(),
                buildEventLedger(currentUser, tenantId, canViewAgencyFinance, YearMonth.from(today)),
                buildToday(currentUser, access, tenantId, today, canViewAgencyFinance, TODAY_LIMIT, null));
    }

    /**
     * The same «На сьогодні» list for one person, for the 9:00 plan in Telegram, kept to the clients
     * that person is on ({@code projectClients}, from {@code ProjectAudience}): someone who may open
     * every client still hears only about their own. Events without a client count only for whoever
     * added them. The caller binds {@link TenantContext} to that person's tenant first.
     */
    @Transactional(readOnly = true)
    public List<TodayItemDto> todayFor(SecurityUser person, LocalDate today, Set<UUID> projectClients) {
        MemberAccess access = accessService.accessFor(person);
        boolean canViewAgencyFinance = RoleAccessPolicy.forRole(person.getRole()).ownsTenant()
                && access.canView(AppSection.FINANCE);
        return buildToday(person, access, person.getTenantId(), today, canViewAgencyFinance, Integer.MAX_VALUE,
                projectClients);
    }

    private static final int TODAY_LIMIT = 20;
    private static final int OVERDUE_LOOKBACK_DAYS = 30;
    private static final List<String> WHEN_ORDER = List.of("OVERDUE", "TODAY", "TOMORROW");
    private static final List<String> KIND_ORDER =
            List.of("CLIENT_REQUEST", "EVENT", "PAYMENT", "CHECK", "APPROVAL", "PUBLICATION", "TARGET_TASK");

    /**
     * The «На сьогодні» block: overdue first, then today, then tomorrow.
     * Each source is gated on its own section and on the caller's own
     * clients, so an SMM sees her posts, a targetologist his ad tasks, and
     * only the owner sees who owes the agency money.
     */
    private List<TodayItemDto> buildToday(SecurityUser currentUser, MemberAccess access, UUID tenantId,
                                          LocalDate today, boolean canViewAgencyFinance, int limit,
                                          Set<UUID> projectClients) {
        LocalDate tomorrow = today.plusDays(1);
        List<TodayItemDto> items = new ArrayList<>();
        // In the app: every client this person may open. In Telegram: only the ones they are on.
        List<Client> scopedClients = projectClients == null
                ? clientVisibility.visibleClients(currentUser)
                : clientVisibility.visibleClients(currentUser).stream()
                        .filter(client -> projectClients.contains(client.getId()))
                        .toList();

        boolean content = access.canView(AppSection.CONTENT);
        boolean target = access.canView(AppSection.TARGET);
        Set<UUID> visibleClientIds = content || target
                ? scopedClients.stream().map(Client::getId).collect(Collectors.toSet())
                : Set.of();

        if (content && !visibleClientIds.isEmpty()) {
            postRepository
                    .findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                            tenantId, visibleClientIds, today.minusDays(OVERDUE_LOOKBACK_DAYS), tomorrow)
                    .stream()
                    .filter(post -> post.getStatus() != PostStatus.PUBLISHED && post.getStatus() != PostStatus.CHECK)
                    .forEach(post -> items.add(new TodayItemDto(
                            post.getStatus() == PostStatus.REVIEW ? "APPROVAL" : "PUBLICATION",
                            whenOf(post.getScheduledDate(), today),
                            post.getScheduledDate(),
                            post.getTitle(),
                            post.getClientId().toString(),
                            post.getClientName(),
                            post.getType().name(),
                            null,
                            null,
                            post.getPlatforms().stream().map(Enum::name).toList())));
        }

        // «Перевірка в агенції»: content waiting for this person's check, whatever its date.
        if (content && !visibleClientIds.isEmpty()) {
            Set<PostType> checkable = agencyCheck.checkableTypes(currentUser);
            if (!checkable.isEmpty()) {
                postRepository.findByOwnerIdAndClientIdInAndStatusOrderByScheduledDateAscTitleAsc(
                                tenantId, visibleClientIds, PostStatus.CHECK).stream()
                        .filter(post -> checkable.contains(post.getType()))
                        .forEach(post -> items.add(new TodayItemDto(
                                "CHECK",
                                "TODAY",
                                post.getScheduledDate(),
                                post.getTitle(),
                                post.getClientId().toString(),
                                post.getClientName(),
                                post.getType().name(),
                                null,
                                null,
                                post.getPlatforms().stream().map(Enum::name).toList())));
            }
        }

        if (target && !visibleClientIds.isEmpty()) {
            targetTaskRepository.findByOwnerIdAndClientIdIn(tenantId, visibleClientIds).stream()
                    .filter(task -> task.getStatus() != TargetTaskStatus.DONE)
                    .filter(task -> task.getDueDate() != null && !task.getDueDate().isAfter(tomorrow))
                    .filter(task -> !task.getDueDate().isBefore(today.minusDays(OVERDUE_LOOKBACK_DAYS)))
                    .forEach(task -> items.add(new TodayItemDto(
                            "TARGET_TASK",
                            whenOf(task.getDueDate(), today),
                            task.getDueDate(),
                            task.getTitle(),
                            task.getClientId().toString(),
                            task.getClientName(),
                            task.getKind() != null ? task.getKind().name() : null,
                            null,
                            null,
                            List.of())));
        }

        // Events added by hand (Zoom, a shoot, a meeting): on the day and the day before. One tied to
        // a client is for the people who see that client.
        Instant dayStart = today.atStartOfDay(KYIV).toInstant();
        Instant dayAfterTomorrow = tomorrow.plusDays(1).atStartOfDay(KYIV).toInstant();
        List<EventLogEntry> manualEvents = eventLogEntryRepository
                .findByOwnerIdAndTagAndOccurredAtBetweenOrderByOccurredAtAsc(tenantId, EventTag.EVENT, dayStart,
                        dayAfterTomorrow.minusNanos(1));
        if (!manualEvents.isEmpty()) {
            Map<UUID, String> eventClients = scopedClients.stream()
                    .collect(Collectors.toMap(Client::getId, Client::getName));
            UUID personId = currentUser.getUserId();
            manualEvents.stream()
                    .filter(event -> event.getClientId() == null
                            ? projectClients == null || personId.equals(event.getCreatedBy() == null
                                    ? tenantId : event.getCreatedBy())
                            : eventClients.containsKey(event.getClientId()))
                    .forEach(event -> {
                        var at = event.getOccurredAt().atZone(KYIV);
                        items.add(new TodayItemDto(
                                "EVENT",
                                whenOf(at.toLocalDate(), today),
                                at.toLocalDate(),
                                event.getDescription(),
                                event.getClientId() != null ? event.getClientId().toString() : null,
                                event.getClientId() != null ? eventClients.get(event.getClientId()) : null,
                                event.getKind() != null ? event.getKind().name() : null,
                                null,
                                null,
                                List.of(),
                                at.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")),
                                event.getMeetingUrl()));
                    });
        }

        // «Новий запит» from a client's cabinet: on the list until someone marks it done, urgent ones
        // first; the date is when the client sent it.
        if (access.canView(AppSection.CLIENTS)) {
            List<Client> clients = scopedClients;
            Map<UUID, String> clientNames = clients.stream().collect(Collectors.toMap(Client::getId, Client::getName));
            clientWorkService.openRequests(tenantId, clientNames.keySet()).forEach(request -> {
                LocalDate sent = LocalDate.ofInstant(request.getCreatedAt(), KYIV);
                items.add(new TodayItemDto(
                        "CLIENT_REQUEST",
                        // An open request is today's work however old; «Терміново» says the rest.
                        "TODAY",
                        sent,
                        request.getTitle(),
                        request.getClientId().toString(),
                        clientNames.get(request.getClientId()),
                        request.isUrgent() ? "URGENT" : request.getStatus().name(),
                        null,
                        null,
                        List.of()));
            });
        }

        if (canViewAgencyFinance) {
            financeEntryRepository
                    .findByOwnerIdAndPaymentStatusAndDueDateBefore(tenantId, PaymentStatus.PENDING, tomorrow.plusDays(1))
                    .stream()
                    .filter(entry -> entry.getType().isIncoming())
                    .forEach(entry -> items.add(new TodayItemDto(
                            "PAYMENT",
                            whenOf(entry.getDueDate(), today),
                            entry.getDueDate(),
                            entry.getTitle(),
                            entry.getClientId() != null ? entry.getClientId().toString() : null,
                            entry.getClientName() != null ? entry.getClientName() : entry.getCounterparty(),
                            null,
                            entry.getAmount(),
                            entry.getCurrency(),
                            List.of())));
        }

        return items.stream()
                .sorted(Comparator
                        .comparing((TodayItemDto item) -> WHEN_ORDER.indexOf(item.when()))
                        .thenComparing(item -> KIND_ORDER.indexOf(item.kind()))
                        .thenComparing(item -> "URGENT".equals(item.detail()) ? 0 : 1)
                        .thenComparing(item -> item.time() == null ? "" : item.time())
                        .thenComparing(TodayItemDto::date)
                        .thenComparing(item -> item.title() == null ? "" : item.title()))
                .limit(limit)
                .toList();
    }

    private static String whenOf(LocalDate date, LocalDate today) {
        if (date.isBefore(today)) {
            return "OVERDUE";
        }
        return date.isEqual(today) ? "TODAY" : "TOMORROW";
    }

    private String formatDateLabel(LocalDate date) {
        String weekday = date.getDayOfWeek().getDisplayName(TextStyle.FULL, UK);
        String formatted = date.format(DateTimeFormatter.ofPattern("d MMMM", UK));
        return capitalize(weekday) + ", " + formatted;
    }

    private String capitalize(String value) {
        return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private String greeting(SecurityUser currentUser) {
        return "Гарного дня!";
    }

    private Revenue buildRevenue(UUID tenantId, LocalDate today) {
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth previousMonth = currentMonth.minusMonths(1);

        BigDecimal currentTotal = sumIncome(tenantId, currentMonth);
        BigDecimal previousTotal = sumIncome(tenantId, previousMonth);

        double deltaPercent = previousTotal.signum() == 0
                ? 0.0
                : currentTotal.subtract(previousTotal)
                        .divide(previousTotal, 4, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100))
                        .doubleValue();

        List<RevenuePoint> series = buildCumulativeSeries(tenantId, currentMonth);

        return new Revenue(currentTotal, "UAH", deltaPercent, series);
    }

    private BigDecimal sumIncome(UUID tenantId, YearMonth month) {
        return financeEntryRepository
                .findByOwnerIdAndEntryDateBetween(tenantId, month.atDay(1), month.atEndOfMonth())
                .stream()
                .filter(entry -> entry.getType() == FinanceEntryType.INCOME)
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private List<RevenuePoint> buildCumulativeSeries(UUID tenantId, YearMonth month) {
        List<FinanceEntry> incomeEntries = financeEntryRepository
                .findByOwnerIdAndEntryDateBetween(tenantId, month.atDay(1), month.atEndOfMonth())
                .stream()
                .filter(entry -> entry.getType() == FinanceEntryType.INCOME)
                .sorted((a, b) -> a.getEntryDate().compareTo(b.getEntryDate()))
                .toList();

        List<RevenuePoint> series = new ArrayList<>();
        BigDecimal running = BigDecimal.ZERO;
        for (FinanceEntry entry : incomeEntries) {
            running = running.add(entry.getAmount());
            series.add(new RevenuePoint(entry.getEntryDate(), running));
        }
        return series;
    }

    /**
     * FR-05 replaces the old directly-seeded {@code attention_item} table:
     * "needs attention" is now a real signal computed from {@code Client.status}
     * rather than placeholder data (see backend CLAUDE.md "Known simplifications").
     * Every client's status here has equal weight, so severity doesn't
     * distinguish HIGH/MID the way the placeholder data used to — that
     * gradation would need the richer per-client signal (unpaid invoice,
     * silent lead, etc.) the same CLAUDE.md note describes as future work.
     */
    private List<AttentionItemDto> buildAttentionItems(SecurityUser currentUser) {
        // Row-scoped like the content-plan strip below it (FR-05, requirement
        // #19): the Clients grant decides whether this panel appears, this
        // decides whose clients fill it. Reading the tenant's ATTENTION
        // clients directly would hand an SMM the names and latest activity of
        // accounts they cannot even open.
        return clientVisibility.visibleClients(currentUser).stream()
                .filter(client -> client.getStatus() == ClientStatus.ATTENTION)
                .sorted(Comparator.comparing(Client::getName))
                .limit(4)
                .map(client -> {
                    Optional<EventLogEntry> latestEvent = latestEvent(client);
                    return new AttentionItemDto(
                            "MID",
                            client.getName(),
                            latestEvent.map(EventLogEntry::getDescription).orElse("—"),
                            latestEvent.map(entry -> RelativeTimeFormatter.format(entry.getOccurredAt(), Instant.now()))
                                    .orElse("—"),
                            true);
                })
                .toList();
    }

    private Optional<EventLogEntry> latestEvent(Client client) {
        return eventLogEntryRepository
                .findByOwnerIdAndClientIdOrderByOccurredAtDesc(client.getOwnerId(), client.getId(), PageRequest.of(0, 1))
                .stream()
                .findFirst();
    }

    /**
     * FR-08's "SMM бачить у контент-плані лише публікації прикріплених до
     * нього клієнтів" applies to this strip too — it is the same plan, five
     * days of it. The Content grant decides whether the panel appears at all
     * (see {@code getOverview}); this decides whose posts fill it.
     */
    private List<ContentPlanDayDto> buildContentPlanWeek(SecurityUser currentUser, UUID tenantId, LocalDate today) {
        LocalDate monday = today.with(DayOfWeek.MONDAY);
        LocalDate friday = monday.plusDays(4);

        Set<UUID> visibleClientIds = clientVisibility.visibleClients(currentUser).stream()
                .map(Client::getId)
                .collect(Collectors.toSet());
        if (visibleClientIds.isEmpty()) {
            return List.of();
        }

        return postRepository
                .findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                        tenantId, visibleClientIds, monday, friday)
                .stream()
                .map(post -> new ContentPlanDayDto(
                        WEEKDAY_LABELS.getOrDefault(post.getScheduledDate().getDayOfWeek(), ""),
                        post.getScheduledDate(),
                        post.getClientName() + " — " + post.getTitle(),
                        post.getStatus().name()))
                .toList();
    }

    /**
     * What a team member sees in the finance strip instead of the agency's
     * picture: their own payouts this month, and nothing else. Same recipient
     * rule as {@code GET /finance/my-salary} — the member is the authenticated
     * principal. No payouts this month is an empty list, not two ₴0 rows: the
     * frontend says "nothing paid yet" for that.
     */
    private FinanceSummary buildPersonalPaySummary(SecurityUser currentUser, UUID tenantId, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        List<FinanceEntry> payouts = financeEntryRepository
                .findByOwnerIdAndRecipientUserIdAndTypeAndEntryDateBetween(
                        tenantId, currentUser.getUserId(), FinanceEntryType.PAYOUT,
                        month.atDay(1), month.atEndOfMonth());
        if (payouts.isEmpty()) {
            return new FinanceSummary("PERSONAL", List.of());
        }

        BigDecimal paid = payouts.stream().filter(FinanceEntry::isSettled)
                .map(FinanceEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pending = payouts.stream().filter(entry -> !entry.isSettled())
                .map(FinanceEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = paid.add(pending);

        return new FinanceSummary("PERSONAL", List.of(
                new FinanceRowDto("Виплачено", paid, percentOf(paid, total), "brand"),
                new FinanceRowDto("Очікує виплати", pending, percentOf(pending, total), "gold")));
    }

    private FinanceSummary buildFinanceSummary(UUID tenantId, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        List<FinanceEntry> entries = financeEntryRepository
                .findByOwnerIdAndEntryDateBetween(tenantId, month.atDay(1), month.atEndOfMonth());

        BigDecimal income = sumByType(entries, FinanceEntryType.INCOME);
        BigDecimal teamExpenses = sumByType(entries, FinanceEntryType.PAYOUT);
        BigDecimal taxReserve = sumByType(entries, FinanceEntryType.TAX);

        MonthlyGoal goal = monthlyGoalRepository
                .findFirstByOwnerIdAndGoalMonthLessThanEqualOrderByGoalMonthDesc(tenantId, month.toString())
                .orElse(null);
        BigDecimal revenueGoal = goal != null ? goal.getRevenueGoal() : BigDecimal.ZERO;
        BigDecimal taxReserveGoal = taxService.reserveFor(tenantId, month, settledIncome(entries))
                .orElse(goal != null ? goal.taxReserveGoalFor(income) : BigDecimal.ZERO);

        List<FinanceRowDto> rows = List.of(
                new FinanceRowDto("Дохід", income, percentOf(income, revenueGoal), "brand",
                        positiveOrNull(revenueGoal)),
                new FinanceRowDto("Витрати команди", teamExpenses, percentOf(teamExpenses, income), "info",
                        positiveOrNull(income)),
                new FinanceRowDto("Резерв на податки", taxReserve, percentOf(taxReserve, taxReserveGoal), "gold",
                        positiveOrNull(taxReserveGoal)));

        return new FinanceSummary("AGENCY", rows, goal != null);
    }

    private static BigDecimal positiveOrNull(BigDecimal value) {
        return value != null && value.signum() > 0 ? value : null;
    }

    private static BigDecimal settledIncome(List<FinanceEntry> entries) {
        return entries.stream()
                .filter(entry -> entry.getType() == FinanceEntryType.INCOME && entry.isSettled())
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal sumByType(List<FinanceEntry> entries, FinanceEntryType type) {
        return entries.stream()
                .filter(entry -> entry.getType() == type)
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private int percentOf(BigDecimal value, BigDecimal ofGoal) {
        if (ofGoal == null || ofGoal.signum() <= 0) {
            return 0;
        }
        int percent = value.divide(ofGoal, 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .intValue();
        return Math.min(100, Math.max(0, percent));
    }

    /**
     * How many clients each person on the team is staffed on, counted from the clients themselves
     * (Diana, Dec 24: the stored figures were never updated and showed 0 for everyone). Archived
     * clients don't count. The bar is measured against each person's norm, «скільки клієнтів може
     * вести», which the owner sets in «Команда»; without one there is no bar, only the count.
     */
    private List<TeamMemberDto> buildTeamWorkload(UUID tenantId) {
        List<Client> clients = clientRepository.findByOwnerId(tenantId).stream()
                .filter(client -> client.getStatus() != ClientStatus.ARCHIVED)
                .toList();
        Map<UUID, Long> clientsPerPerson = clients.isEmpty() ? Map.of()
                : clientAssigneeRepository.findByOwnerIdAndClientIdIn(tenantId,
                                clients.stream().map(Client::getId).toList()).stream()
                        .collect(Collectors.groupingBy(ClientAssignee::getUserId, Collectors.counting()));
        List<TeamMemberDto> members = new ArrayList<>(userAccountRepository.findByAgencyOwnerId(tenantId).stream()
                .filter(account -> account.getStatus() != UserStatus.DEACTIVATED)
                .map(account -> {
                    int count = clientsPerPerson.getOrDefault(account.getId(), 0L).intValue();
                    Integer norm = account.getClientNorm();
                    int percent = norm == null || norm <= 0 ? 0 : Math.round(count * 100f / norm);
                    return new TeamMemberDto(account.getFullName(), account.getRole().name(), percent, count, norm);
                })
                .toList());
        return members.stream()
                .sorted(Comparator.comparingInt(TeamMemberDto::clientCount).reversed())
                .limit(6)
                .toList();
    }

    /**
     * The ledger is an activity feed, not a finance report, so it isn't gated
     * wholesale — but the money on it is: without the Finance grant the
     * amount and its IN/OUT direction are withheld, which is the same thing
     * an entry that was never monetary looks like. The description stays,
     * because "who did what" is what the feed is for.
     */
    /**
     * «Реєстр подій» for any month (Diana, Dec 24: it grew forever, and an event planned half a year
     * ahead sat on top). The overview opens on the current month.
     */
    @Transactional(readOnly = true)
    public List<LedgerEntryDto> eventLedgerFor(SecurityUser currentUser, YearMonth month) {
        UUID tenantId = TenantContext.currentTenantId();
        boolean canViewAgencyFinance = RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()
                && accessService.accessFor(currentUser).canView(AppSection.FINANCE);
        return buildEventLedger(currentUser, tenantId, canViewAgencyFinance, month);
    }

    private List<LedgerEntryDto> buildEventLedger(SecurityUser currentUser, UUID tenantId,
                                                  boolean canViewAgencyFinance, YearMonth month) {
        List<EventLogEntry> entries = eventLogEntryRepository.findByOwnerIdAndOccurredAtBetweenOrderByOccurredAtDesc(
                tenantId, month.atDay(1).atStartOfDay(KYIV).toInstant(),
                month.plusMonths(1).atDay(1).atStartOfDay(KYIV).toInstant().minusNanos(1),
                PageRequest.of(0, LEDGER_FETCH));
        // An event added by hand for a client is for the people who see that client.
        Set<UUID> visibleClientIds = entries.stream().anyMatch(entry -> entry.getTag() == EventTag.EVENT
                && entry.getClientId() != null)
                ? clientVisibility.visibleClients(currentUser).stream().map(Client::getId).collect(Collectors.toSet())
                : Set.of();
        return entries.stream()
                // A MONEY entry's description is itself the finding ("Оплатила рахунок
                // MUSE'23"), so withholding only its amount would still tell a member
                // which invoices were paid. They get the feed without those lines.
                .filter(entry -> canViewAgencyFinance || entry.getTag() != EventTag.MONEY)
                .filter(entry -> entry.getTag() != EventTag.EVENT || entry.getClientId() == null
                        || visibleClientIds.contains(entry.getClientId()))
                .limit(LEDGER_LIMIT)
                .map(entry -> {
                    BigDecimal amount = canViewAgencyFinance ? entry.getAmount() : null;
                    var at = entry.getOccurredAt().atZone(KYIV);
                    boolean manual = entry.getTag() == EventTag.EVENT;
                    return new LedgerEntryDto(
                            at.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")),
                            entry.getActorInitials(),
                            entry.getActorName(),
                            entry.getDescription(),
                            entry.getTag().name(),
                            amount,
                            amount == null ? "NONE" : amount.signum() >= 0 ? "IN" : "OUT",
                            at.toLocalDate(),
                            manual && entry.getKind() != null ? entry.getKind().name() : null,
                            manual ? entry.getId().toString() : null,
                            ManualEventService.canDelete(currentUser, entry),
                            manual && entry.isShowToClient(),
                            manual ? entry.getMeetingUrl() : null);
                })
                .toList();
    }
}