package com.frilanceos.backend.finance;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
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
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;

    public FinanceService(FinanceEntryRepository financeEntryRepository,
                           MonthlyGoalRepository monthlyGoalRepository,
                           ClientVisibility clientVisibility,
                           AccessService accessService) {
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
                summarize(tenantId, yearMonth, monthEntries, previousEntries, overdue, today),
                flow(yearMonth, monthEntries, today),
                register.stream()
                        .filter(entry -> type == null || entry.getType() == type)
                        .sorted(registerOrder(today))
                        .map(entry -> toDto(entry, yearMonth, today))
                        .toList());
    }

    @Transactional
    public FinanceEntryDto createEntry(SecurityUser currentUser, CreateFinanceEntryRequest request) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        Client client = resolveClient(currentUser, request.clientId());
        requireDueAfterIssue(request.entryDate(), request.dueDate());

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
                trimToNull(request.counterparty()),
                request.paymentStatus() != null ? request.paymentStatus() : PaymentStatus.PAID,
                request.paymentMethod(),
                request.dueDate(),
                trimToNull(request.invoiceNumber()));
        financeEntryRepository.save(entry);
        return toDto(entry, YearMonth.from(entry.getEntryDate()), LocalDate.now());
    }

    @Transactional
    public FinanceEntryDto updateEntry(SecurityUser currentUser, UUID entryId, UpdateFinanceEntryRequest request) {
        accessService.requireEdit(currentUser, AppSection.FINANCE);
        FinanceEntry entry = findOrThrow(entryId);
        // Re-resolved rather than trusted, the same reason updatePost does it:
        // an id the member cannot see must not become the client an operation
        // is filed against.
        Client client = resolveClient(currentUser, request.clientId());
        requireDueAfterIssue(request.entryDate(), request.dueDate());

        entry.update(
                request.type(),
                request.amount(),
                request.entryDate(),
                request.title().trim(),
                trimToNull(request.description()),
                client != null ? client.getId() : null,
                client != null ? client.getName() : null,
                trimToNull(request.counterparty()),
                request.paymentStatus(),
                request.paymentMethod(),
                request.dueDate(),
                trimToNull(request.invoiceNumber()));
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

        BigDecimal taxReserveGoal = monthlyGoalRepository
                .findByOwnerIdAndGoalMonth(tenantId, month.toString())
                .map(MonthlyGoal::getTaxReserveGoal)
                .orElse(BigDecimal.ZERO);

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
                !YearMonth.from(entry.getEntryDate()).equals(viewedMonth));
    }
}
