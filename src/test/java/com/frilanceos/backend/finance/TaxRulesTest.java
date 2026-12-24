package com.frilanceos.backend.finance;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.finance.TaxRules.Status;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

/** The 2027 figures, worked out from the minimum wage of 9 546 грн (Diana, Dec 24). */
class TaxRulesTest {

    @Test
    void group2PaysFixedAmountsEachMonth() {
        TaxRules.MonthTax tax = TaxRules.monthTax(Status.FOP2, YearMonth.of(2027, 3), new BigDecimal("50000"));
        assertThat(tax.singleTax()).isEqualByComparingTo("1909.20");
        assertThat(tax.militaryLevy()).isEqualByComparingTo("954.60");
        assertThat(tax.esv()).isEqualByComparingTo("2100.12");
        assertThat(tax.total()).isEqualByComparingTo("4963.92");
    }

    @Test
    void group3PaysAShareOfIncome() {
        TaxRules.MonthTax tax = TaxRules.monthTax(Status.FOP3, YearMonth.of(2027, 3), new BigDecimal("100000"));
        assertThat(tax.singleTax()).isEqualByComparingTo("5000");
        assertThat(tax.militaryLevy()).isEqualByComparingTo("1000");
        TaxRules.MonthTax vat = TaxRules.monthTax(Status.FOP3_VAT, YearMonth.of(2027, 3), new BigDecimal("100000"));
        assertThat(vat.singleTax()).isEqualByComparingTo("3000");
    }

    @Test
    void limitsAndQuarterlyEsvFor2027() {
        assertThat(TaxRules.yearLimit(Status.FOP2, 2027)).isEqualByComparingTo("7961364");
        assertThat(TaxRules.yearLimit(Status.FOP3, 2027)).isEqualByComparingTo("11140182");
        assertThat(TaxRules.quarterEsv(2027)).isEqualByComparingTo("6300.36");
        // 2026 still uses its own minimum wage.
        assertThat(TaxRules.monthTax(Status.FOP2, YearMonth.of(2026, 12), BigDecimal.ZERO).militaryLevy())
                .isEqualByComparingTo("864.70");
    }

    @Test
    void aWeekendDeadlineMovesToMonday() {
        assertThat(TaxRules.workday(LocalDate.of(2027, 3, 20))).isEqualTo(LocalDate.of(2027, 3, 22));
        assertThat(TaxRules.workday(LocalDate.of(2027, 3, 19))).isEqualTo(LocalDate.of(2027, 3, 19));
    }
}
