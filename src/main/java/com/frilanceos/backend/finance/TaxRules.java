package com.frilanceos.backend.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.TreeMap;

/**
 * Every tax figure Vedy uses, in one place, so a change in the law is one edit here (Diana, Dec 24).
 * Sources, checked on Dec 24, 2026: the minimum wage for 2027 from the Verkhovna Rada's news on the
 * 2027 budget law (adopted Dec 10, 2026); the rates, bases and deadlines from tax.gov.ua (the single
 * tax for group 2 up to 20% of the minimum wage, group 3 5% or 3% with VAT, the military levy 10% of
 * the minimum wage for groups 1-2 and 1% of income for group 3, ЄСВ at least 22% of the minimum
 * wage; income limits of 834 and 1167 minimum wages). Group 1 and companies are not covered yet.
 */
public final class TaxRules {

    private TaxRules() {
    }

    /** The tax statuses the helper knows. OTHER keeps the manual percent. */
    public enum Status { FOP2, FOP3, FOP3_VAT, OTHER }

    /** The minimum wage on Jan 1 of each year; a year not listed uses the latest one known. */
    private static final TreeMap<Integer, BigDecimal> MIN_WAGE = new TreeMap<>(Map.of(
            2026, new BigDecimal("8647"),
            2027, new BigDecimal("9546")));

    private static final BigDecimal ESV_SHARE = new BigDecimal("0.22");
    private static final BigDecimal GROUP2_TAX_SHARE = new BigDecimal("0.20");
    private static final BigDecimal GROUP12_LEVY_SHARE = new BigDecimal("0.10");
    private static final BigDecimal GROUP3_RATE = new BigDecimal("0.05");
    private static final BigDecimal GROUP3_VAT_RATE = new BigDecimal("0.03");
    private static final BigDecimal GROUP3_LEVY_RATE = new BigDecimal("0.01");
    private static final int GROUP2_LIMIT_WAGES = 834;
    private static final int GROUP3_LIMIT_WAGES = 1167;

    public static BigDecimal minWage(int year) {
        var entry = MIN_WAGE.floorEntry(year);
        return entry != null ? entry.getValue() : MIN_WAGE.firstEntry().getValue();
    }

    /** What one month costs: the single tax, the military levy and ЄСВ, on {@code income} received that month. */
    public record MonthTax(BigDecimal singleTax, BigDecimal militaryLevy, BigDecimal esv) {
        public BigDecimal total() {
            return singleTax.add(militaryLevy).add(esv);
        }
    }

    public static MonthTax monthTax(Status status, YearMonth month, BigDecimal income) {
        BigDecimal wage = minWage(month.getYear());
        BigDecimal esv = money(wage.multiply(ESV_SHARE));
        return switch (status) {
            case FOP2 -> new MonthTax(money(wage.multiply(GROUP2_TAX_SHARE)), money(wage.multiply(GROUP12_LEVY_SHARE)), esv);
            case FOP3 -> new MonthTax(money(income.multiply(GROUP3_RATE)), money(income.multiply(GROUP3_LEVY_RATE)), esv);
            case FOP3_VAT -> new MonthTax(money(income.multiply(GROUP3_VAT_RATE)),
                    money(income.multiply(GROUP3_LEVY_RATE)), esv);
            case OTHER -> new MonthTax(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        };
    }

    /** The year's income limit for the group; null when the status has none here. */
    public static BigDecimal yearLimit(Status status, int year) {
        return switch (status) {
            case FOP2 -> minWage(year).multiply(BigDecimal.valueOf(GROUP2_LIMIT_WAGES));
            case FOP3, FOP3_VAT -> minWage(year).multiply(BigDecimal.valueOf(GROUP3_LIMIT_WAGES));
            case OTHER -> null;
        };
    }

    public static BigDecimal quarterEsv(int year) {
        return money(minWage(year).multiply(ESV_SHARE).multiply(BigDecimal.valueOf(3)));
    }

    /** A deadline that falls on a weekend moves to Monday (public holidays are not counted). */
    public static LocalDate workday(LocalDate day) {
        if (day.getDayOfWeek() == DayOfWeek.SATURDAY) {
            return day.plusDays(2);
        }
        if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            return day.plusDays(1);
        }
        return day;
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
