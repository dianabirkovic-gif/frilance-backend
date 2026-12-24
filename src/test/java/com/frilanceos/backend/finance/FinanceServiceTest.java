package com.frilanceos.backend.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.finance.dto.CreateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceEntryDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The register's arithmetic, without a database: what counts as income, what
 * "overdue" means when nothing stores it, and which rows a month is allowed to
 * show. The integration test proves the same shape survives Postgres and the
 * JWT filter.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FinanceServiceTest {

    @Mock
    private FinanceEntryRepository financeEntryRepository;
    @Mock
    private MonthlyGoalRepository monthlyGoalRepository;
    @Mock
    private ClientRepository clientRepository;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private UserAccountRepository userAccountRepository;

    private FinanceService financeService;

    private final UUID tenantId = UUID.randomUUID();
    private final SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);
    private final YearMonth month = YearMonth.from(LocalDate.now());

    @BeforeEach
    void setUp() {
        financeService = new FinanceService(financeEntryRepository, monthlyGoalRepository,
                new ClientVisibility(clientRepository, clientAssigneeRepository), accessService,
                userAccountRepository, new TaxService(org.mockito.Mockito.mock(UserAccountRepository.class), financeEntryRepository));
        TenantContext.set(tenantId, tenantId);
        when(accessService.accessFor(any())).thenReturn(
                com.frilanceos.backend.auth.MemberAccess.uniform(com.frilanceos.backend.auth.AccessLevel.FULL));
        when(clientRepository.findByOwnerId(tenantId)).thenReturn(List.of());
        when(monthlyGoalRepository.findByOwnerIdAndGoalMonth(any(), any())).thenReturn(Optional.empty());
        when(financeEntryRepository.findByOwnerIdAndPaymentStatusAndDueDateBefore(any(), any(), any()))
                .thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private FinanceEntry entry(FinanceEntryType type, String amount, LocalDate date,
                                PaymentStatus status, LocalDate dueDate) {
        FinanceEntry entry = new FinanceEntry(tenantId, type, new BigDecimal(amount), "UAH", date,
                type.name() + " " + amount, null, null, null, null, status, PaymentMethod.INVOICE,
                dueDate, null);
        ReflectionTestUtils.setField(entry, "id", UUID.randomUUID());
        return entry;
    }

    private void stubMonth(List<FinanceEntry> current, List<FinanceEntry> previous) {
        when(financeEntryRepository.findByOwnerIdAndEntryDateBetween(tenantId, month.atDay(1),
                month.atEndOfMonth())).thenReturn(current);
        YearMonth prev = month.minusMonths(1);
        when(financeEntryRepository.findByOwnerIdAndEntryDateBetween(tenantId, prev.atDay(1),
                prev.atEndOfMonth())).thenReturn(previous);
    }

    // ---- The totals count settled money only ------------------------------

    /**
     * An invoice that has been sent is not income. This is the property that
     * makes the reference mockup's own ₴184 200 exclude the ₴41 000 sitting
     * unpaid in its table, and it is the whole reason PENDING is a state.
     */
    @Test
    void unpaidInvoiceIsInTheRegisterButNotInTheIncome() {
        FinanceEntry paid = entry(FinanceEntryType.INCOME, "32000", month.atDay(2), PaymentStatus.PAID, null);
        FinanceEntry pending = entry(FinanceEntryType.INCOME, "41000", month.atDay(3), PaymentStatus.PENDING,
                LocalDate.now().plusDays(30));
        stubMonth(List.of(paid, pending), List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.summary().income()).isEqualByComparingTo("32000");
        assertThat(finance.entries()).hasSize(2);
    }

    /**
     * The tax reserve is money set aside out of profit, not an expense —
     * DESIGN_SYSTEM.md 12.7 gives it its own card for exactly that reason, and
     * subtracting it here would make the profit card disagree with the mockup
     * it was ported from.
     */
    @Test
    void taxReserveIsItsOwnTotalAndNotSubtractedFromProfit() {
        stubMonth(List.of(
                entry(FinanceEntryType.INCOME, "100000", month.atDay(2), PaymentStatus.PAID, null),
                entry(FinanceEntryType.PAYOUT, "40000", month.atDay(3), PaymentStatus.PAID, null),
                entry(FinanceEntryType.EXPENSE, "10000", month.atDay(4), PaymentStatus.PAID, null),
                entry(FinanceEntryType.TAX, "18420", month.atDay(5), PaymentStatus.PAID, null)),
                List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.summary().expenses()).isEqualByComparingTo("50000");
        assertThat(finance.summary().netProfit()).isEqualByComparingTo("50000");
        assertThat(finance.summary().taxReserve()).isEqualByComparingTo("18420");
    }

    /** A "+100%" measured against an empty month is a number the screen would be inventing. */
    @Test
    void deltaIsNullWhenThePreviousMonthHasNothingToCompareAgainst() {
        stubMonth(List.of(entry(FinanceEntryType.INCOME, "50000", month.atDay(2), PaymentStatus.PAID, null)),
                List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.summary().incomeDeltaPercent()).isNull();
    }

    @Test
    void deltaComparesAgainstThePreviousMonth() {
        stubMonth(List.of(entry(FinanceEntryType.INCOME, "120000", month.atDay(2), PaymentStatus.PAID, null)),
                List.of(entry(FinanceEntryType.INCOME, "100000", month.minusMonths(1).atDay(2),
                        PaymentStatus.PAID, null)));

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.summary().incomeDeltaPercent()).isEqualTo(20);
    }

    // ---- «Прострочено» is derived, never stored ---------------------------

    @Test
    void pendingPastItsDueDateReadsAsOverdue() {
        FinanceEntry late = entry(FinanceEntryType.INCOME, "18000", month.atDay(1), PaymentStatus.PENDING,
                LocalDate.now().minusDays(3));
        stubMonth(List.of(late), List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        FinanceEntryDto dto = finance.entries().get(0);
        assertThat(dto.paymentStatus()).isEqualTo("PENDING");
        assertThat(dto.overdue()).isTrue();
        assertThat(finance.summary().overdueCount()).isEqualTo(1);
        assertThat(finance.summary().overdueReceivable()).isEqualByComparingTo("18000");
    }

    /** No deadline means nothing is late, however long the row sits there. */
    @Test
    void pendingWithNoDueDateIsNeverOverdue() {
        stubMonth(List.of(entry(FinanceEntryType.INCOME, "18000", month.atDay(1), PaymentStatus.PENDING, null)),
                List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.entries().get(0).overdue()).isFalse();
        assertThat(finance.summary().overdueCount()).isZero();
    }

    @Test
    void paidIsNeverOverdueEvenPastItsDueDate() {
        stubMonth(List.of(entry(FinanceEntryType.INCOME, "18000", month.atDay(1), PaymentStatus.PAID,
                LocalDate.now().minusDays(30))), List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.entries().get(0).overdue()).isFalse();
    }

    // ---- Carrying an overdue invoice forward ------------------------------

    /**
     * An overdue receivable that vanishes because the month rolled over is one
     * nobody chases — this is the mockup's «28 черв» row sitting in a July
     * table.
     */
    @Test
    void anOverdueInvoiceFromAnotherMonthIsCarriedIntoThisOne() {
        FinanceEntry lastMonth = entry(FinanceEntryType.INCOME, "18000", month.minusMonths(1).atDay(28),
                PaymentStatus.PENDING, LocalDate.now().minusDays(5));
        stubMonth(List.of(), List.of(lastMonth));
        when(financeEntryRepository.findByOwnerIdAndPaymentStatusAndDueDateBefore(
                eq(tenantId), eq(PaymentStatus.PENDING), any())).thenReturn(List.of(lastMonth));

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.entries()).hasSize(1);
        assertThat(finance.entries().get(0).carriedOver()).isTrue();
        assertThat(finance.entries().get(0).overdue()).isTrue();
    }

    /**
     * Carrying it forward must not also count it twice when it is overdue
     * *inside* the month being viewed — it is already in that month's rows.
     */
    @Test
    void anOverdueInvoiceInsideTheViewedMonthIsNotAddedTwice() {
        FinanceEntry thisMonth = entry(FinanceEntryType.INCOME, "18000", month.atDay(1),
                PaymentStatus.PENDING, LocalDate.now().minusDays(1));
        stubMonth(List.of(thisMonth), List.of());
        when(financeEntryRepository.findByOwnerIdAndPaymentStatusAndDueDateBefore(
                eq(tenantId), eq(PaymentStatus.PENDING), any())).thenReturn(List.of(thisMonth));

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.entries()).hasSize(1);
        assertThat(finance.entries().get(0).carriedOver()).isFalse();
        assertThat(finance.summary().overdueCount()).isEqualTo(1);
    }

    /** Overdue rides at the top; burying it under this month's news defeats carrying it at all. */
    @Test
    void overdueSortsAboveEverythingElse() {
        FinanceEntry recent = entry(FinanceEntryType.INCOME, "32000", month.atDay(20), PaymentStatus.PAID, null);
        FinanceEntry late = entry(FinanceEntryType.INCOME, "18000", month.atDay(1), PaymentStatus.PENDING,
                LocalDate.now().minusDays(4));
        stubMonth(List.of(recent, late), List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.entries().get(0).amount()).isEqualByComparingTo("18000");
        assertThat(finance.entries().get(1).amount()).isEqualByComparingTo("32000");
    }

    // ---- The chip filters the table, not the cards ------------------------

    @Test
    void theTypeFilterNarrowsTheTableAndLeavesTheTotalsAlone() {
        stubMonth(List.of(
                entry(FinanceEntryType.INCOME, "100000", month.atDay(2), PaymentStatus.PAID, null),
                entry(FinanceEntryType.PAYOUT, "40000", month.atDay(3), PaymentStatus.PAID, null)),
                List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), FinanceEntryType.PAYOUT);

        assertThat(finance.entries()).hasSize(1);
        assertThat(finance.entries().get(0).direction()).isEqualTo("OUT");
        assertThat(finance.summary().income()).isEqualByComparingTo("100000");
    }

    // ---- The cash-flow series ---------------------------------------------

    /**
     * A flat line to the 31st reads as a business that stopped rather than a
     * month that has not happened yet, so the series ends at today.
     */
    @Test
    void theFlowSeriesStopsAtTodayForTheCurrentMonth() {
        stubMonth(List.of(entry(FinanceEntryType.INCOME, "10000", month.atDay(1), PaymentStatus.PAID, null)),
                List.of());

        FinanceDto finance = financeService.getFinance(owner, null, month.toString(), null);

        assertThat(finance.flow()).hasSize(LocalDate.now().getDayOfMonth());
        assertThat(finance.flow().get(finance.flow().size() - 1).cumulativeIncome())
                .isEqualByComparingTo("10000");
    }

    @Test
    void theFlowSeriesIsEmptyForAMonthThatHasNotStarted() {
        YearMonth next = month.plusMonths(1);
        when(financeEntryRepository.findByOwnerIdAndEntryDateBetween(tenantId, next.atDay(1),
                next.atEndOfMonth())).thenReturn(List.of());
        when(financeEntryRepository.findByOwnerIdAndEntryDateBetween(tenantId, month.atDay(1),
                month.atEndOfMonth())).thenReturn(List.of());

        FinanceDto finance = financeService.getFinance(owner, null, next.toString(), null);

        assertThat(finance.flow()).isEmpty();
    }

    // ---- Writes ------------------------------------------------------------

    @Test
    void aNewOperationIsPaidUnlessTheCallerSaysOtherwise() {
        when(financeEntryRepository.save(any(FinanceEntry.class))).thenAnswer(invocation -> {
            FinanceEntry saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            return saved;
        });

        FinanceEntryDto dto = financeService.createEntry(owner, new CreateFinanceEntryRequest(
                FinanceEntryType.EXPENSE, new BigDecimal("3400"), LocalDate.now(), "  Meta Ads  ",
                null, null, null, null, PaymentMethod.AGENCY_CARD, null, null, null));

        assertThat(dto.paymentStatus()).isEqualTo("PAID");
        assertThat(dto.title()).isEqualTo("Meta Ads");
        assertThat(dto.currency()).isEqualTo("UAH");
    }

    /** A deadline before the issue date would make a row overdue the moment it was created. */
    @Test
    void aDueDateBeforeTheIssueDateIsRefused() {
        assertThatThrownBy(() -> financeService.createEntry(owner, new CreateFinanceEntryRequest(
                FinanceEntryType.INCOME, new BigDecimal("18000"), LocalDate.now(), "Рахунок",
                null, null, null, PaymentStatus.PENDING, PaymentMethod.INVOICE,
                LocalDate.now().minusDays(1), "0143", null)))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> {
                    ApiException api = (ApiException) thrown;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getCode()).isEqualTo(FinanceService.DUE_BEFORE_ISSUE_CODE);
                });
    }

    /** Another tenant's row is not this tenant's to read, edit or delete. */
    @Test
    void anEntryBelongingToAnotherTenantIsNotFound() {
        FinanceEntry foreign = new FinanceEntry(UUID.randomUUID(), FinanceEntryType.INCOME,
                new BigDecimal("1"), "UAH", LocalDate.now(), "Чуже", null, null, null, null,
                PaymentStatus.PAID, PaymentMethod.CARD, null, null);
        UUID foreignId = UUID.randomUUID();
        ReflectionTestUtils.setField(foreign, "id", foreignId);
        when(financeEntryRepository.findById(foreignId)).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> financeService.deleteEntry(owner, foreignId))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> assertThat(((ApiException) thrown).getStatus())
                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    /** Reads are gated on the Finance grant, not on being able to reach the URL. */
    @Test
    void readingTheRegisterRequiresTheFinanceGrant() {
        org.mockito.Mockito.doThrow(ApiException.forbidden("No access to finance"))
                .when(accessService).requireView(owner, AppSection.FINANCE);

        assertThatThrownBy(() -> financeService.getFinance(owner, null, month.toString(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> assertThat(((ApiException) thrown).getStatus())
                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    // ---- «Моя зп»: a member sees only their own pay -----------------------

    private FinanceEntry payout(UUID recipient, String amount, PaymentStatus status) {
        FinanceEntry entry = new FinanceEntry(tenantId, FinanceEntryType.PAYOUT, new BigDecimal(amount), "UAH",
                LocalDate.now(), "Зарплата", null, null, null, "Хтось", status, PaymentMethod.BANK_TRANSFER,
                null, null, recipient);
        ReflectionTestUtils.setField(entry, "id", UUID.randomUUID());
        return entry;
    }

    @Test
    void mySalaryAsksForTheCallersOwnPayoutsAndNeverChecksTheFinanceGrant() {
        UUID me = UUID.randomUUID();
        SecurityUser smm = new SecurityUser(me, tenantId, Role.SMM);
        when(financeEntryRepository.findByOwnerIdAndRecipientUserIdAndTypeAndEntryDateBetween(
                tenantId, me, FinanceEntryType.PAYOUT, month.atDay(1), month.atEndOfMonth()))
                .thenReturn(List.of(payout(me, "20000", PaymentStatus.PAID),
                        payout(me, "5000", PaymentStatus.PENDING)));

        var salary = financeService.getMySalary(smm, null);

        assertThat(salary.paidTotal()).isEqualByComparingTo("20000");
        assertThat(salary.pendingTotal()).isEqualByComparingTo("5000");
        assertThat(salary.payments()).hasSize(2);
        // The recipient id is the caller's, from the principal: nobody else's is ever queried.
        org.mockito.Mockito.verify(financeEntryRepository, org.mockito.Mockito.never())
                .findByOwnerIdAndEntryDateBetween(any(), any(), any());
        org.mockito.Mockito.verifyNoInteractions(accessService);
    }

    @Test
    void onlyAPayoutMayBeAddressedToAMember() {
        assertThatThrownBy(() -> financeService.createEntry(owner, new CreateFinanceEntryRequest(
                FinanceEntryType.INCOME, new BigDecimal("100"), LocalDate.now(), "Рахунок",
                null, null, null, null, PaymentMethod.INVOICE, null, null, UUID.randomUUID())))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> assertThat(((ApiException) thrown).getStatus())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void aRecipientOutsideTheTenantIsNotFound() {
        UUID stranger = UUID.randomUUID();
        when(userAccountRepository.findByIdAndAgencyOwnerId(stranger, tenantId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> financeService.createEntry(owner, new CreateFinanceEntryRequest(
                FinanceEntryType.PAYOUT, new BigDecimal("100"), LocalDate.now(), "ЗП",
                null, null, null, null, PaymentMethod.BANK_TRANSFER, null, null, stranger)))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> assertThat(((ApiException) thrown).getStatus())
                        .isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void aViewOnlyFinanceGrantDoesNotGetTheMemberRoster() {
        SecurityUser viewer = new SecurityUser(UUID.randomUUID(), tenantId, Role.PROJECT_MANAGER);
        when(accessService.accessFor(viewer)).thenReturn(
                com.frilanceos.backend.auth.MemberAccess.uniform(com.frilanceos.backend.auth.AccessLevel.READ));

        FinanceDto finance = financeService.getFinance(viewer, null, month.toString(), null);

        org.assertj.core.api.Assertions.assertThat(finance.members()).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(userAccountRepository);
    }
}
