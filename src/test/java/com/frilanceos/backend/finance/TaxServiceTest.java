package com.frilanceos.backend.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.finance.TaxRules.Status;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What falls due and when, and the morning reminder five days ahead (Diana, Dec 24). */
class TaxServiceTest {

    private final UserAccountRepository accounts = mock(UserAccountRepository.class);
    private final FinanceEntryRepository entries = mock(FinanceEntryRepository.class);
    private final TaxService service = new TaxService(accounts, entries);
    private final UUID tenant = UUID.randomUUID();

    @Test
    void group2PaysMonthlyEsvQuarterlyAndFilesOnceAYear() {
        when(entries.findByOwnerIdAndEntryDateBetween(eq(tenant), any(), any())).thenReturn(List.of());
        List<TaxService.Deadline> due = service.deadlines(tenant, Status.FOP2, LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 4, 30));
        assertThat(due).extracting(TaxService.Deadline::date).containsExactly(
                LocalDate.of(2027, 1, 20), LocalDate.of(2027, 1, 20), LocalDate.of(2027, 2, 22),
                LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 22), LocalDate.of(2027, 4, 20),
                LocalDate.of(2027, 4, 20));
        assertThat(due).extracting(TaxService.Deadline::what)
                .contains("Річна декларація за 2026 рік зі звітом з ЄСВ", "ЄСВ за 1 квартал 2027");
    }

    @Test
    void group3FilesFortyDaysAfterTheQuarterAndPaysTenDaysLater() {
        when(entries.findByOwnerIdAndEntryDateBetween(eq(tenant), any(), any())).thenReturn(List.of());
        List<TaxService.Deadline> due = service.deadlines(tenant, Status.FOP3, LocalDate.of(2027, 5, 1),
                LocalDate.of(2027, 5, 31));
        assertThat(due).extracting(TaxService.Deadline::date)
                .containsExactly(LocalDate.of(2027, 5, 10), LocalDate.of(2027, 5, 20));
    }

    @Test
    void paidAQuarterAheadGroup2GetsOneReminderWithThreeMonths() {
        when(entries.findByOwnerIdAndEntryDateBetween(eq(tenant), any(), any())).thenReturn(List.of());
        List<TaxService.Deadline> due = service.deadlines(tenant, Status.FOP2, TaxService.Schedule.QUARTERLY,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 4, 30));
        assertThat(due).extracting(TaxService.Deadline::date).containsExactly(
                LocalDate.of(2027, 1, 20), LocalDate.of(2027, 1, 20), LocalDate.of(2027, 3, 1),
                LocalDate.of(2027, 4, 20), LocalDate.of(2027, 4, 20));
        assertThat(due.get(0).what()).isEqualTo("Єдиний податок і військовий збір за 1 квартал 2027 наперед");
        assertThat(due.get(0).amount()).isEqualByComparingTo("8591.40");
        assertThat(due.get(1).what()).isEqualTo("ЄСВ за 1 квартал 2027 наперед");
    }

    @Test
    void remindsFiveDaysAheadWithTheAmount() {
        UserAccount owner = mock(UserAccount.class);
        when(owner.getId()).thenReturn(tenant);
        when(owner.getTaxStatus()).thenReturn("FOP2");
        when(entries.findByOwnerIdAndEntryDateBetween(eq(tenant), any(), any())).thenReturn(List.of());

        String text = service.reminderFor(owner, LocalDate.of(2027, 1, 15));
        assertThat(text).contains("До 20.01 треба")
                .contains("Єдиний податок і військовий збір за січень: 2 863,8 грн")
                .contains("не порада бухгалтера");
        assertThat(service.reminderFor(owner, LocalDate.of(2027, 1, 16))).isNull();
    }
}
