package com.frilanceos.backend.finance;

import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.finance.TaxRules.MonthTax;
import com.frilanceos.backend.finance.TaxRules.Status;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tax helper (Diana, Dec 24): the owner picks ФОП group 2 or 3; Vedy works out the month's single
 * tax, military levy and ЄСВ, lists what is due and when, warns when the year's income nears the
 * group's limit, and sends Telegram reminders. A helper, not an accountant: figures live in
 * {@link TaxRules}, deadlines that fall on a weekend move to Monday, public holidays are not counted.
 */
@Service
public class TaxService {

    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");
    /** A reminder goes out this many days before the deadline. */
    static final int REMIND_DAYS_BEFORE = 5;
    private static final BigDecimal WARN_SHARE = new BigDecimal("0.90");

    public record Deadline(LocalDate date, String what, BigDecimal amount) {
    }

    /** How the owner pays: each month by its deadline, or a quarter in advance by the quarter's first deadline. */
    public enum Schedule { MONTHLY, QUARTERLY }

    public record TaxProfile(String status, String schedule, BigDecimal singleTax, BigDecimal militaryLevy, BigDecimal esv,
                             BigDecimal total, BigDecimal yearIncome, BigDecimal yearLimit, Integer limitPercent,
                             List<Deadline> deadlines) {
    }

    private final UserAccountRepository userAccountRepository;
    private final FinanceEntryRepository financeEntryRepository;

    public TaxService(UserAccountRepository userAccountRepository, FinanceEntryRepository financeEntryRepository) {
        this.userAccountRepository = userAccountRepository;
        this.financeEntryRepository = financeEntryRepository;
    }

    @Transactional(readOnly = true)
    public TaxProfile profile(SecurityUser currentUser) {
        return profileOf(ownerOf(currentUser), LocalDate.now(KYIV));
    }

    @Transactional
    public TaxProfile setStatus(SecurityUser currentUser, String status, String schedule) {
        UserAccount owner = ownerOf(currentUser);
        if (schedule != null) {
            try {
                owner.setTaxSchedule(Schedule.valueOf(schedule).name());
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("Unknown tax schedule");
            }
        }
        if (status != null) {
            try {
                Status.valueOf(status);
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("Unknown tax status");
            }
        }
        owner.setTaxStatus(status);
        return profileOf(owner, LocalDate.now(KYIV));
    }

    /** The tax to set aside in {@code month} for a ФОП status; empty when none is chosen or it is OTHER. */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> reserveFor(UUID tenantId, YearMonth month, BigDecimal income) {
        return statusOf(userAccountRepository.findById(tenantId).orElse(null))
                .filter(status -> status != Status.OTHER)
                .map(status -> TaxRules.monthTax(status, month, income).total());
    }

    TaxProfile profileOf(UserAccount owner, LocalDate today) {
        Optional<Status> status = statusOf(owner);
        if (status.isEmpty()) {
            return new TaxProfile(null, scheduleOf(owner).name(), null, null, null, null, null, null, null, List.of());
        }
        if (status.get() == Status.OTHER) {
            return new TaxProfile(Status.OTHER.name(), scheduleOf(owner).name(), null, null, null, null, null, null,
                    null, List.of());
        }
        YearMonth month = YearMonth.from(today);
        BigDecimal monthIncome = settledIncome(owner.getId(), month.atDay(1), month.atEndOfMonth());
        BigDecimal yearIncome = settledIncome(owner.getId(), today.withDayOfYear(1), today.withMonth(12).withDayOfMonth(31));
        MonthTax tax = TaxRules.monthTax(status.get(), month, monthIncome);
        BigDecimal limit = TaxRules.yearLimit(status.get(), today.getYear());
        Integer percent = limit == null || limit.signum() == 0 ? null
                : yearIncome.multiply(BigDecimal.valueOf(100)).divide(limit, 0, RoundingMode.HALF_UP).intValue();
        return new TaxProfile(status.get().name(), scheduleOf(owner).name(), tax.singleTax(), tax.militaryLevy(), tax.esv(), tax.total(),
                yearIncome, limit, percent,
                deadlines(owner.getId(), status.get(), scheduleOf(owner), today, today.plusDays(100)));
    }

    /** What falls due between {@code from} and {@code to}, soonest first. */
    List<Deadline> deadlines(UUID tenantId, Status status, LocalDate from, LocalDate to) {
        return deadlines(tenantId, status, Schedule.MONTHLY, from, to);
    }

    /**
     * Paid a quarter in advance, group 2's single tax and levy for the three months and the quarter's ЄСВ come
     * as one payment by the 20th of the quarter's first month (the first month's own deadline), so one
     * reminder covers them. Group 3's tax follows its declaration either way.
     */
    List<Deadline> deadlines(UUID tenantId, Status status, Schedule schedule, LocalDate from, LocalDate to) {
        boolean quarterly = schedule == Schedule.QUARTERLY;
        List<Deadline> result = new ArrayList<>();
        for (YearMonth month = YearMonth.from(from).minusMonths(3); !month.atDay(1).isAfter(to);
                month = month.plusMonths(1)) {
            if (quarterly && month.getMonthValue() % 3 == 1) {
                YearMonth last = month.plusMonths(2);
                LocalDate date = TaxRules.workday(month.atDay(20));
                if (status == Status.FOP2) {
                    MonthTax tax = TaxRules.monthTax(status, month, BigDecimal.ZERO);
                    result.add(new Deadline(date, "Єдиний податок і військовий збір за " + quarterName(last)
                            + " наперед", tax.singleTax().add(tax.militaryLevy()).multiply(BigDecimal.valueOf(3))));
                }
                result.add(new Deadline(date, "ЄСВ за " + quarterName(last) + " наперед",
                        TaxRules.quarterEsv(month.getYear())));
            }
            if (status == Status.FOP2 && !quarterly) {
                MonthTax tax = TaxRules.monthTax(status, month, BigDecimal.ZERO);
                result.add(new Deadline(TaxRules.workday(month.atDay(20)),
                        "Єдиний податок і військовий збір за " + monthName(month),
                        tax.singleTax().add(tax.militaryLevy())));
            }
            if (month.getMonthValue() % 3 == 0) {
                // The quarter ending with this month.
                YearMonth first = month.minusMonths(2);
                LocalDate end = month.atEndOfMonth();
                if (!quarterly) {
                    result.add(new Deadline(TaxRules.workday(month.plusMonths(1).atDay(20)),
                            "ЄСВ за " + quarterName(month), TaxRules.quarterEsv(month.getYear())));
                }
                if (status == Status.FOP3 || status == Status.FOP3_VAT) {
                    LocalDate declaration = TaxRules.workday(end.plusDays(40));
                    BigDecimal income = settledIncome(tenantId, first.atDay(1), end);
                    BigDecimal due = TaxRules.monthTax(status, month, income).singleTax()
                            .add(TaxRules.monthTax(status, month, income).militaryLevy());
                    result.add(new Deadline(declaration, "Декларація за " + quarterName(month)
                            + " (з військовим збором" + (month.getMonthValue() == 12 ? " і звітом з ЄСВ" : "") + ")", null));
                    result.add(new Deadline(TaxRules.workday(declaration.plusDays(10)),
                            "Єдиний податок і військовий збір за " + quarterName(month), due));
                }
                if (status == Status.FOP2 && month.getMonthValue() == 12) {
                    result.add(new Deadline(TaxRules.workday(end.plusDays(60)),
                            "Річна декларація за " + month.getYear() + " рік зі звітом з ЄСВ", null));
                }
            }
        }
        return result.stream()
                .filter(deadline -> !deadline.date().isBefore(from) && !deadline.date().isAfter(to))
                .sorted(Comparator.comparing(Deadline::date))
                .toList();
    }

    /**
     * The morning's Telegram reminder for the owner, or null: what falls due in {@link #REMIND_DAYS_BEFORE}
     * days, and on the 1st of a month a word when the year's income is past 90% of the group's limit.
     */
    @Transactional(readOnly = true)
    public String reminderFor(UserAccount owner, LocalDate today) {
        Optional<Status> status = statusOf(owner).filter(s -> s != Status.OTHER);
        if (status.isEmpty()) {
            return null;
        }
        LocalDate target = today.plusDays(REMIND_DAYS_BEFORE);
        List<Deadline> due = deadlines(owner.getId(), status.get(), scheduleOf(owner), target, target);
        List<String> lines = new ArrayList<>();
        for (Deadline deadline : due) {
            lines.add("• " + deadline.what() + (deadline.amount() != null && deadline.amount().signum() > 0
                    ? ": " + amount(deadline.amount()) + " грн" : ""));
        }
        StringBuilder text = new StringBuilder();
        if (!lines.isEmpty()) {
            text.append("🧾 До ").append(DAY.format(target)).append(" треба:\n").append(String.join("\n", lines));
        }
        if (today.getDayOfMonth() == 1) {
            BigDecimal limit = TaxRules.yearLimit(status.get(), today.getYear());
            BigDecimal income = settledIncome(owner.getId(), today.withDayOfYear(1), today);
            if (limit != null && income.compareTo(limit.multiply(WARN_SHARE)) >= 0) {
                if (!text.isEmpty()) {
                    text.append("\n\n");
                }
                text.append("⚠️ Дохід за рік уже ").append(amount(income)).append(" грн з ліміту ")
                        .append(amount(limit)).append(" грн для вашої групи.");
            }
        }
        if (text.isEmpty()) {
            return null;
        }
        return text.append("\n\nЦе підказка Vedy, а не порада бухгалтера.").toString();
    }

    private BigDecimal settledIncome(UUID tenantId, LocalDate from, LocalDate to) {
        return financeEntryRepository.findByOwnerIdAndEntryDateBetween(tenantId, from, to).stream()
                .filter(entry -> entry.getType() == FinanceEntryType.INCOME && entry.isSettled())
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Schedule scheduleOf(UserAccount owner) {
        return owner != null && Schedule.QUARTERLY.name().equals(owner.getTaxSchedule())
                ? Schedule.QUARTERLY : Schedule.MONTHLY;
    }

    private static Optional<Status> statusOf(UserAccount owner) {
        if (owner == null || owner.getTaxStatus() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Status.valueOf(owner.getTaxStatus()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private UserAccount ownerOf(SecurityUser currentUser) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the account's owner sets the tax status");
        }
        return userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    private static final String[] MONTHS = {"січень", "лютий", "березень", "квітень", "травень", "червень",
            "липень", "серпень", "вересень", "жовтень", "листопад", "грудень"};

    private static String monthName(YearMonth month) {
        return MONTHS[month.getMonthValue() - 1];
    }

    private static String quarterName(YearMonth lastMonth) {
        return ((lastMonth.getMonthValue() - 1) / 3 + 1) + " квартал " + lastMonth.getYear();
    }

    static String amount(BigDecimal value) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.forLanguageTag("uk-UA"));
        symbols.setGroupingSeparator(' ');
        symbols.setDecimalSeparator(',');
        DecimalFormat format = new DecimalFormat("#,##0.##", symbols);
        return format.format(value);
    }
}
