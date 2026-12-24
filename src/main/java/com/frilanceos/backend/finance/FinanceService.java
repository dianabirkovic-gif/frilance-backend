package com.frilanceos.backend.finance;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.finance.dto.CreateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceClientDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceEntryDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceFlowPointDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceMemberDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.MySalaryDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.MySalaryPaymentDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceSummaryDto;
import com.frilanceos.backend.finance.dto.UpdateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.UpdatePaymentStatusRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * FR-09: the agency's register. Every query is scoped to
 * {@code TenantContext.currentTenantId()} — see this repo's CLAUDE.md
 * "Tenant isolation" before adding one that isn't.
 *
 * <p>Unlike the clients and content-plan services there is exactly one access
 * check here, not two. {@link AccessService} answers "may this member open /
 * write in the Finance section", and that is the whole answer: a member with
 * the grant sees the agency's whole financial picture, which is already how
 * the dashboard's revenue hero and finance strip behave. {@link
 * ClientVisibility} still guards which client an operation may be *filed
 * against* — you cannot invoice an account you cannot see — but it does not
 * narrow what the register shows. See
 * {@code ../freelance-all/new-requirements.md} #26.
 */
@Service
public class FinanceService {

    /**
     * Nothing in this product sets a tenant currency yet, and FR-09's
     * multi-currency conversion is explicitly out of scope, so every operation
     * is recorded in hryvnia. The column exists so that the day a tenant
     * currency arrives, the rows already say which one they were.
     */
    static final String DEFAULT_CURRENCY = "UAH";

    /** Tagged for the UI, which must say this in Ukrainian rather than echo the message. */
    static final String DUE_BEFORE_ISSUE_CODE = "DUE_BEFORE_ISSUE";

    private final FinanceEntryRepository financeEntryRepository;
    private final MonthlyGoalRepository monthlyGoalRepository;
    private final TaxService taxService;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;

    public FinanceService(FinanceEntryRepository financeEntryRepository,
                           MonthlyGoalRepository monthlyGoalRepository,
                           ClientVisibility clientVisibility,
                           AccessService accessService,
                           UserAccountRepository userAccountRepository,
                           TaxService taxService) {
        this.taxService = taxService;
        this.userAccountRepository = userAccountRepository;
        this.financeEntryRepository = financeEntryRepository;
        this.monthlyGoalRepository = monthlyGoalRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
    }

    /**
     * One month of the register: stat cards, cash-flow chart, operations table
     * and the screen's own client picker.
     *
     * <p>{@code clientId} narrows the whole screen — the totals and the chart
     * as well as the table — because "this client's finances" is a question
     * worth answering. {@code type} narrows only the table: it is the mockup's
     * chip row, and the stat cards above it already <em>are</em> the breakdown
     * by type, so filtering them by one type would leave three cards agreeing
     * with each other and nothing else.
     */
    @Transactional(readOnly = true)
    public FinanceDto getFinance(SecurityUser currentUser, UUID clientId, String month, FinanceEntryType type) {
        accessService.requireView(currentUser, AppSection.FINANCE);

        UUID tenantId = TenantContext.currentTenantId();
        YearMonth yearMonth = parseMonth(month);
        LocalDate today = LocalDate.now();

        List<FinanceClientDto> clients = clientVisibility.visibleClients(currentUser).stream()
                .sorted(Comparator.comparing(Client::getName))
                .map(client -> new FinanceClientDto(client.getId().toString(), client.getName()))
                .toList();

        // Resolved through the same visibility rule the create form uses, so an
        // id from outside the member's clients 404s instead of returning an
        // empty month that reads as "nothing happened here".
        UUID selectedClientId = clientId != null
                ? clientVisibility.findVisibleOrThrow(currentUser, clientId).getId()
                : null;

        List<FinanceEntry> monthEntries = entriesIn(tenantId, selectedClientId, yearMonth);
        List<FinanceEntry> previousEntries = entriesIn(tenantId, selectedClientId, yearMonth.minusMonths(1));

        // Unpaid and past its deadline, whatever month it was issued in. The
        // register carries these forward until they are settled — the mockup's
        // own «28 черв» row sitting in a July table.
        List<FinanceEntry> carriedOverdue = carriedOverdue(tenantId, selectedClientId, yearMonth, today);

        List<FinanceEntry> register = new ArrayList<>(monthEntries);
        register.addAll(carriedOverdue);

        List<FinanceEntry> overdue = register.stream()
                .filter(entry -> entry.isOverdue(today))
                .toList();

        return new FinanceDto(
                yearMonth.toString(),
                DEFAULT_CURRENCY,
                selectedClientId != null ? selectedClientId.toString() : null,
                type != null ? type.name() : null,
                clients,
                // The roster is only for the payout recipient picker, i.e. for those who can
                // write the register; GET /team stays the owner's, so view-only gets nothing.
                accessService.accessFor(currentUser).canEdit(AppSection.FINANCE)
                        ? activeMembers(tenantId) : List.of(),
                summarize(tenantId, yearMonth, monthEntries, previousEntries, overdue, today),
                flow(yearMonth, monthEntries, today),
                register.stream()
                        .filter(entry -> type == null || entry.getType() == type)
                        .sorted(registerOrder(today))
                        .map(entry -> toDto(entry, yearMonth, today))
                        .toList());
    }

    /**
     * «Моя зп»: the caller's own payouts for one month, and nothing else.
     *
     * <p>Deliberately <em>no</em> {@link AccessService} check. Every team member
     * may see their own pay whatever their Finance grant says — the grant opens
     * the agency-wide register, this opens one's own line of it. The whole
     * boundary is the recipient filter: the id comes from the authenticated
     * principal, never from a request parameter, so there is no input that
     * could ask for somebody else's pay. The DTO is its own narrow shape for
     * the same reason (see {@code MySalaryDto}).
     */
    @Transactional(readOnly = true)
    public MySalaryDto getMySalary(SecurityUser currentUser, String month) {
        UUID tenantId = TenantContext.currentTenantId();
        YearMonth yearMonth = parseMonth(month);
        LocalDate today = LocalDate.now();

        List<FinanceEntry> payouts = financeEntryRepository
                .findByOwnerIdAndRecipientUserIdAndTypeAndEntryDateBetween(
                        tenantId, currentUser.getUserId(), FinanceEntryType.PAYOUT,
                        yearMonth.atDay(1), yearMonth.atEndOfMonth());

        BigDecimal paid = payouts.stream().filter(FinanceEntry::isSettled)
                .map(FinanceEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pending = payouts.stream().filter(entry -> !entry.isSettled())
                .map(FinanceEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);

        return new MySalaryDto(
                yearMonth.toString(),
                DEFAULT_CURRENCY,
                paid,
                pending,
                payouts.stream()
                        .sorted(Comparator.comparing(FinanceEntry::getEntryDate).reversed()
                                .thenComparing(FinanceEntry::getTitle))
                        .map(entry -> new MySalaryPaymentDto(
                                entry.getId().toString(),
                                entry.getTitle(),
                                entry.getDescription(),
                                entry.getAmount(),
                                entry.getCurrency(),
                                entry.getEntryDate(),
                                entry.getDueDate(),
                                entry.getPaymentStatus().name(),
                                entry.isOverdue(today),
                                entry.getPaymentMethod().name()))
                        .toList());
    }

    @Transactional
    public FinanceEntryDto createEntry(SecurityUser currentUser, CreateFinanceEntryRequest request) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        requireTeamForPayout(currentUser, request.type(), null);
        Client client = resolveClient(currentUser, request.clientId());
        requireDueAfterIssue(request.entryDate(), request.dueDate());
        UserAccount recipient = resolveRecipient(request.type(), request.recipientUserId());

        FinanceEntry entry = new FinanceEntry(
                TenantContext.currentTenantId(),
                request.type(),
                request.amount(),
                DEFAULT_CURRENCY,
                request.entryDate(),
                request.title().trim(),
                trimToNull(request.description()),
                client != null ? client.getId() : null,
                client != null ? client.getName() : null,
                counterpartyFor(recipient, request.counterparty()),
                request.paymentStatus() != null ? request.paymentStatus() : PaymentStatus.PAID,
                request.paymentMethod(),
                request.dueDate(),
                trimToNull(request.invoiceNumber()),
                recipient != null ? recipient.getId() : null);
        financeEntryRepository.save(entry);
        return toDto(entry, YearMonth.from(entry.getEntryDate()), LocalDate.now());
    }

    @Transactional
    public FinanceEntryDto updateEntry(SecurityUser currentUser, UUID entryId, UpdateFinanceEntryRequest request) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        FinanceEntry entry = findOrThrow(entryId);
        requireTeamForPayout(currentUser, request.type(), entry.getType());
        // Re-resolved rather than trusted, the same reason updatePost does it:
        // an id the member cannot see must not become the client an operation
        // is filed against.
        Client client = resolveClient(currentUser, request.clientId());
        requireDueAfterIssue(request.entryDate(), request.dueDate());
        UserAccount recipient = resolveRecipient(request.type(), request.recipientUserId());

        entry.update(
                request.type(),
                request.amount(),
                request.entryDate(),
                request.title().trim(),
                trimToNull(request.description()),
                client != null ? client.getId() : null,
                client != null ? client.getName() : null,
                counterpartyFor(recipient, request.counterparty()),
                request.paymentStatus(),
                request.paymentMethod(),
                request.dueDate(),
                trimToNull(request.invoiceNumber()),
                recipient != null ? recipient.getId() : null);
        return toDto(entry, YearMonth.from(entry.getEntryDate()), LocalDate.now());
    }

    /** The drawer's status stepper — the module's most frequent write. */
    @Transactional
    public FinanceEntryDto updatePaymentStatus(SecurityUser currentUser, UUID entryId,
                                                UpdatePaymentStatusRequest request) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        FinanceEntry entry = findOrThrow(entryId);
        entry.updatePaymentStatus(request.paymentStatus());
        return toDto(entry, YearMonth.from(entry.getEntryDate()), LocalDate.now());
    }

    /**
     * «Повторити на наступний місяць» on a project card: the client's operations of {@code month}
     * (all of them, or those with no client when {@code clientId} is null) copied into the next
     * month as not yet paid, each on the same day of the month. Running it twice adds nothing:
     * a line already there (same type, title, amount and recipient) is skipped.
     */
    @Transactional
    public RepeatMonthResult repeatMonth(SecurityUser currentUser, UUID clientId, String month) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        UUID tenantId = TenantContext.currentTenantId();
        Client client = resolveClient(currentUser, clientId);
        YearMonth from = parseMonth(month);
        YearMonth to = from.plusMonths(1);

        List<FinanceEntry> source = entriesOfProject(tenantId, client, from);
        List<FinanceEntry> existing = entriesOfProject(tenantId, client, to);
        int created = 0;
        for (FinanceEntry entry : source) {
            boolean already = existing.stream().anyMatch(other -> other.getType() == entry.getType()
                    && other.getTitle().equals(entry.getTitle())
                    && other.getAmount().compareTo(entry.getAmount()) == 0
                    && java.util.Objects.equals(other.getRecipientUserId(), entry.getRecipientUserId()));
            if (already) {
                continue;
            }
            LocalDate date = to.atDay(Math.min(entry.getEntryDate().getDayOfMonth(), to.lengthOfMonth()));
            LocalDate due = entry.getDueDate() != null ? entry.getDueDate().plusMonths(1) : null;
            if (due != null && due.isBefore(date)) {
                due = date;
            }
            financeEntryRepository.save(new FinanceEntry(tenantId, entry.getType(), entry.getAmount(),
                    entry.getCurrency(), date, entry.getTitle(), entry.getDescription(), entry.getClientId(),
                    entry.getClientName(), entry.getCounterparty(), PaymentStatus.PENDING,
                    entry.getPaymentMethod(), due, null, entry.getRecipientUserId()));
            created++;
        }
        return new RepeatMonthResult(to.toString(), created);
    }

    public record RepeatMonthResult(String month, int created) {
    }

    private List<FinanceEntry> entriesOfProject(UUID tenantId, Client client, YearMonth month) {
        return client != null
                ? financeEntryRepository.findByOwnerIdAndClientIdAndEntryDateBetween(
                        tenantId, client.getId(), month.atDay(1), month.atEndOfMonth())
                : financeEntryRepository.findByOwnerIdAndEntryDateBetween(
                        tenantId, month.atDay(1), month.atEndOfMonth()).stream()
                        .filter(entry -> entry.getClientId() == null)
                        .toList();
    }

    @Transactional
    public void deleteEntry(SecurityUser currentUser, UUID entryId) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        financeEntryRepository.delete(findOrThrow(entryId));
    }

    private List<FinanceEntry> entriesIn(UUID tenantId, UUID clientId, YearMonth month) {
        return clientId != null
                ? financeEntryRepository.findByOwnerIdAndClientIdAndEntryDateBetween(
                        tenantId, clientId, month.atDay(1), month.atEndOfMonth())
                : financeEntryRepository.findByOwnerIdAndEntryDateBetween(
                        tenantId, month.atDay(1), month.atEndOfMonth());
    }

    /**
     * The overdue operations from <em>outside</em> the viewed month. Ones
     * inside it are already in {@code monthEntries}; adding them twice would
     * double every total they touch.
     */
    private List<FinanceEntry> carriedOverdue(UUID tenantId, UUID clientId, YearMonth month, LocalDate today) {
        return financeEntryRepository
                .findByOwnerIdAndPaymentStatusAndDueDateBefore(tenantId, PaymentStatus.PENDING, today)
                .stream()
                .filter(entry -> !YearMonth.from(entry.getEntryDate()).equals(month))
                .filter(entry -> clientId == null || clientId.equals(entry.getClientId()))
                .toList();
    }

    /**
     * Overdue first, longest overdue at the top, then everything else by date
     * descending. Carrying an unpaid invoice into this month and then filing
     * it under its own old date would bury it at the bottom of the table,
     * which is the thing carrying it forward was meant to prevent.
     */
    private static Comparator<FinanceEntry> registerOrder(LocalDate today) {
        return Comparator
                .comparing((FinanceEntry entry) -> !entry.isOverdue(today))
                .thenComparing(entry -> entry.isOverdue(today) ? entry.getDueDate() : LocalDate.MAX)
                .thenComparing(FinanceEntry::getEntryDate, Comparator.reverseOrder())
                .thenComparing(FinanceEntry::getTitle);
    }

    /**
     * The four stat cards. Only settled money is counted: an invoice that has
     * been sent is not income until it is paid, which is why the reference
     * mockup's own «Дохід» excludes the unpaid invoice sitting in its table.
     *
     * <p>The tax reserve is not an expense and is not subtracted from profit —
     * it is money the owner has set aside out of profit, and the mockup shows
     * it as its own card for that reason.
     */
    private FinanceSummaryDto summarize(UUID tenantId, YearMonth month, List<FinanceEntry> entries,
                                         List<FinanceEntry> previous, List<FinanceEntry> overdue, LocalDate today) {
        BigDecimal income = settledSum(entries, FinanceEntryType.INCOME);
        BigDecimal expenses = settledSum(entries, FinanceEntryType.EXPENSE)
                .add(settledSum(entries, FinanceEntryType.PAYOUT));
        BigDecimal taxReserve = settledSum(entries, FinanceEntryType.TAX);

        BigDecimal previousIncome = settledSum(previous, FinanceEntryType.INCOME);
        BigDecimal previousExpenses = settledSum(previous, FinanceEntryType.EXPENSE)
                .add(settledSum(previous, FinanceEntryType.PAYOUT));

        BigDecimal taxReserveGoal = taxService.reserveFor(tenantId, month, income)
                .orElseGet(() -> monthlyGoalRepository
                        .findFirstByOwnerIdAndGoalMonthLessThanEqualOrderByGoalMonthDesc(tenantId, month.toString())
                        .map(goal -> goal.taxReserveGoalFor(income))
                        .orElse(BigDecimal.ZERO));

        List<FinanceEntry> receivable = overdue.stream()
                .filter(entry -> entry.getType().isIncoming())
                .toList();

        return new FinanceSummaryDto(
                income,
                deltaPercent(income, previousIncome),
                expenses,
                deltaPercent(expenses, previousExpenses),
                income.subtract(expenses),
                deltaPercent(income.subtract(expenses), previousIncome.subtract(previousExpenses)),
                taxReserve,
                taxReserveGoal,
                percentOf(taxReserve, taxReserveGoal),
                receivable.stream().map(FinanceEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                receivable.size());
    }

    /**
     * The dual-series Ledger Line: one point per day, cumulative from the 1st.
     * The current month stops at today rather than drawing a flat line to the
     * 31st — a chart that shows zero growth for the rest of the month reads as
     * a business that stopped, not as a month that hasn't happened yet.
     */
    private static List<FinanceFlowPointDto> flow(YearMonth month, List<FinanceEntry> entries, LocalDate today) {
        LocalDate last = month.atEndOfMonth().isAfter(today) ? today : month.atEndOfMonth();
        if (last.isBefore(month.atDay(1))) {
            // A month that hasn't started. Nothing to draw, and no honest way
            // to draw it — the screen shows its empty state.
            return List.of();
        }

        List<FinanceFlowPointDto> points = new ArrayList<>();
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        for (LocalDate day = month.atDay(1); !day.isAfter(last); day = day.plusDays(1)) {
            for (FinanceEntry entry : entries) {
                if (!entry.isSettled() || !entry.getEntryDate().equals(day)) {
                    continue;
                }
                if (entry.getType() == FinanceEntryType.INCOME) {
                    income = income.add(entry.getAmount());
                } else if (entry.getType() != FinanceEntryType.TAX) {
                    expense = expense.add(entry.getAmount());
                }
            }
            points.add(new FinanceFlowPointDto(day, income, expense));
        }
        return points;
    }

    private static BigDecimal settledSum(List<FinanceEntry> entries, FinanceEntryType type) {
        return entries.stream()
                .filter(FinanceEntry::isSettled)
                .filter(entry -> entry.getType() == type)
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Month-on-month change, or null when there is nothing to compare against.
     * A previous month of zero makes every non-zero present look like "+100%",
     * which is a number the screen would be inventing.
     */
    private static Integer deltaPercent(BigDecimal current, BigDecimal previous) {
        if (previous.signum() == 0) {
            return null;
        }
        return current.subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 0, RoundingMode.HALF_UP)
                .intValue();
    }

    /** Clamped to 100: a reserve filled past its goal is full, not 140% of a progress bar. */
    private static int percentOf(BigDecimal value, BigDecimal goal) {
        if (goal == null || goal.signum() <= 0) {
            return 0;
        }
        int percent = value.multiply(BigDecimal.valueOf(100))
                .divide(goal, 0, RoundingMode.HALF_UP)
                .intValue();
        return Math.min(Math.max(percent, 0), 100);
    }

    /**
     * The team member a payout is addressed to. Resolved inside the caller's
     * tenant — an id from another agency 404s the same as one that does not
     * exist — and only a PAYOUT may carry one: a recipient on an invoice would
     * quietly publish that invoice on somebody's «Моя зп».
     */
    private UserAccount resolveRecipient(FinanceEntryType type, UUID recipientUserId) {
        if (recipientUserId == null) {
            return null;
        }
        if (type != FinanceEntryType.PAYOUT) {
            throw ApiException.badRequest("Only a payout can be addressed to a team member");
        }
        return userAccountRepository
                .findByIdAndAgencyOwnerId(recipientUserId, TenantContext.currentTenantId())
                .orElseThrow(() -> ApiException.notFound("Team member not found"));
    }

    /**
     * A freelancer works alone, so «Виплата команді» is not theirs to file: the
     * type is hidden in their cabinet and refused here. An operation that is
     * already a payout keeps its type on edit, so nothing filed before this
     * rule becomes uneditable.
     */
    private static void requireTeamForPayout(SecurityUser currentUser, FinanceEntryType type,
                                             FinanceEntryType currentType) {
        if (type == FinanceEntryType.PAYOUT && currentType != FinanceEntryType.PAYOUT
                && currentUser.getRole() == Role.FREELANCER) {
            throw ApiException.badRequest("A freelancer has no team to pay out to");
        }
    }

    /** The register's «Отримувач» for a payout to a member is their name; free text otherwise. */
    private static String counterpartyFor(UserAccount recipient, String counterparty) {
        return recipient != null ? recipient.getFullName() : trimToNull(counterparty);
    }

    private List<FinanceMemberDto> activeMembers(UUID tenantId) {
        return userAccountRepository.findByAgencyOwnerId(tenantId).stream()
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .sorted(Comparator.comparing(UserAccount::getFullName))
                .map(account -> new FinanceMemberDto(account.getId().toString(), account.getFullName()))
                .toList();
    }

    private Client resolveClient(SecurityUser currentUser, UUID clientId) {
        return clientId != null ? clientVisibility.findVisibleOrThrow(currentUser, clientId) : null;
    }

    /**
     * A deadline before the operation was issued is a typo, not a state worth
     * storing — it would make the row overdue the moment it was created.
     */
    private static void requireDueAfterIssue(LocalDate entryDate, LocalDate dueDate) {
        if (dueDate != null && dueDate.isBefore(entryDate)) {
            throw ApiException.badRequest("Due date cannot precede the issue date")
                    .withCode(DUE_BEFORE_ISSUE_CODE);
        }
    }

    /**
     * Tenant scoping is the whole check — see the class Javadoc on why this
     * module has no row-level second one.
     */
    private FinanceEntry findOrThrow(UUID entryId) {
        return financeEntryRepository.findById(entryId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Finance entry not found"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("Month must be in YYYY-MM format");
        }
    }

    private static FinanceEntryDto toDto(FinanceEntry entry, YearMonth viewedMonth, LocalDate today) {
        return new FinanceEntryDto(
                entry.getId().toString(),
                entry.getType().name(),
                entry.getType().isIncoming() ? "IN" : "OUT",
                entry.getTitle(),
                entry.getDescription(),
                entry.getAmount(),
                entry.getCurrency(),
                entry.getClientId() != null ? entry.getClientId().toString() : null,
                entry.getClientName(),
                entry.getCounterparty(),
                entry.getEntryDate(),
                entry.getDueDate(),
                entry.getPaymentStatus().name(),
                entry.isOverdue(today),
                entry.getPaymentMethod().name(),
                entry.getInvoiceNumber(),
                !YearMonth.from(entry.getEntryDate()).equals(viewedMonth),
                entry.getRecipientUserId() != null ? entry.getRecipientUserId().toString() : null,
                entry.getClientRemindedAt());
    }
}
