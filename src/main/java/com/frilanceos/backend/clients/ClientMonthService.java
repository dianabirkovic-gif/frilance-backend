package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.dto.ClientMonthMarkRequest;
import com.frilanceos.backend.clients.dto.ClientPlanResponse;
import com.frilanceos.backend.clients.dto.ClientPlanResponse.MonthDto;
import com.frilanceos.backend.clients.dto.ClientPlanResponse.MonthItemDto;
import com.frilanceos.backend.clients.dto.ClientPlanResponse.PackageDto;
import com.frilanceos.backend.clients.dto.UpdateClientPackageRequest;
import com.frilanceos.backend.clients.dto.UpdateClientStageRequest;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.finance.FinanceEntry;
import com.frilanceos.backend.finance.FinanceEntryRepository;
import com.frilanceos.backend.finance.FinanceEntryType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The client card's three blocks: the path (walked once), the package (filled once, changed any
 * time) and the month of work, whose checklist is built from the package. A client's month runs
 * from their own start day, e.g. the 20th to the 19th.
 *
 * <p>Payment items are the owner's: they never reach a member, and a member can't tick them. They
 * also tick themselves when «Фінанси» shows the client's income for that month as paid.
 */
@Service
public class ClientMonthService {

    static final String PLAN = "PLAN";
    static final String SHOOT = "SHOOT";
    static final String PAYMENT = "PAYMENT";
    static final String ADVANCE = "ADVANCE";
    static final String ADS = "ADS";
    static final String PUBLISHED = "PUBLISHED";
    static final String REPORT = "REPORT";
    static final String REST = "REST";
    static final String POSTPAYMENT = "POSTPAYMENT";
    private static final Set<String> PAYMENT_KEYS = Set.of(PAYMENT, ADVANCE, REST, POSTPAYMENT);
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final ClientMonthMarkRepository markRepository;
    private final FinanceEntryRepository financeEntryRepository;
    private final UserAccountRepository userAccountRepository;

    public ClientMonthService(ClientVisibility clientVisibility, AccessService accessService,
                              ClientMonthMarkRepository markRepository,
                              FinanceEntryRepository financeEntryRepository,
                              UserAccountRepository userAccountRepository) {
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.markRepository = markRepository;
        this.financeEntryRepository = financeEntryRepository;
        this.userAccountRepository = userAccountRepository;
    }

    @Transactional(readOnly = true)
    public ClientPlanResponse plan(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        return toPlan(client, owner(currentUser), today());
    }

    @Transactional
    public ClientPlanResponse updatePackage(SecurityUser currentUser, UUID clientId,
                                            UpdateClientPackageRequest request) {
        requireOwner(currentUser);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        client.updatePackage(request.smm(), request.shoot(), request.target(), request.postsPerMonth(),
                request.storiesPerMonth(), request.reelsPerMonth(), request.paymentTerms(),
                request.cycleStartDay(), request.monthlyAmount());
        return toPlan(client, true, today());
    }

    @Transactional
    public ClientPlanResponse updateStage(SecurityUser currentUser, UUID clientId, UpdateClientStageRequest request) {
        requireOwner(currentUser);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        client.updateStage(request.stage());
        return toPlan(client, true, today());
    }

    @Transactional
    public ClientPlanResponse mark(SecurityUser currentUser, UUID clientId, ClientMonthMarkRequest request) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        boolean owner = owner(currentUser);
        LocalDate today = today();
        LocalDate start = cycleStart(client.getCycleStartDay(), today);
        boolean known = itemKeys(client, owner).contains(request.key());
        if (!known) {
            throw PAYMENT_KEYS.contains(request.key()) && !owner
                    ? ApiException.forbidden("Only the agency owner can mark payments")
                    : ApiException.badRequest("This item is not in the client's month");
        }
        var existing = markRepository.findByOwnerIdAndClientIdAndCycleStartAndItemKey(
                client.getOwnerId(), client.getId(), start, request.key());
        if (request.done() && existing.isEmpty()) {
            String name = userAccountRepository.findById(currentUser.getUserId())
                    .map(UserAccount::getFullName).orElse(null);
            markRepository.save(new ClientMonthMark(client.getOwnerId(), client.getId(), start, request.key(), name));
        } else if (!request.done()) {
            existing.ifPresent(markRepository::delete);
        }
        markRepository.flush();
        return toPlan(client, owner, today);
    }

    private ClientPlanResponse toPlan(Client client, boolean owner, LocalDate today) {
        PackageDto pkg = new PackageDto(client.isPkgSmm(), client.isPkgShoot(), client.isPkgTarget(),
                client.getPostsPerMonth(), client.getStoriesPerMonth(), client.getReelsPerMonth(),
                owner ? client.getPaymentTerms().name() : null, client.getCycleStartDay(),
                owner ? client.getServiceCost() : null);
        return new ClientPlanResponse(client.getStage().name(), pkg, month(client, owner, today));
    }

    private MonthDto month(Client client, boolean owner, LocalDate today) {
        int day = client.getCycleStartDay();
        LocalDate start = cycleStart(day, today);
        LocalDate next = dayIn(YearMonth.from(start).plusMonths(1), day);
        LocalDate end = next.minusDays(1);
        LocalDate nextEnd = dayIn(YearMonth.from(next).plusMonths(1), day).minusDays(1);
        Map<String, ClientMonthMark> marks = markRepository
                .findByOwnerIdAndClientIdAndCycleStart(client.getOwnerId(), client.getId(), start).stream()
                .collect(Collectors.toMap(ClientMonthMark::getItemKey, Function.identity(), (a, b) -> a));

        BigDecimal amount = client.getServiceCost();
        BigDecimal half = amount == null ? null : amount.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        BigDecimal paidInMonth = owner ? paidIncome(client, start, end) : BigDecimal.ZERO;
        LocalDate advanceDue = start.plusDays(4);

        List<MonthItemDto> items = new ArrayList<>();
        for (String key : itemKeys(client, owner)) {
            BigDecimal itemAmount = null;
            LocalDate due = null;
            boolean fromFinance = false;
            switch (key) {
                case PAYMENT -> {
                    itemAmount = amount;
                    due = advanceDue;
                    fromFinance = covers(paidInMonth, amount);
                }
                case ADVANCE -> {
                    itemAmount = half;
                    due = advanceDue;
                    fromFinance = covers(paidInMonth, half);
                }
                case REST -> {
                    itemAmount = amount == null ? null : amount.subtract(half);
                    due = end;
                    fromFinance = amount != null && paidInMonth.compareTo(amount) >= 0;
                }
                case POSTPAYMENT -> {
                    itemAmount = amount;
                    due = next.plusDays(4);
                    fromFinance = covers(paidIncome(client, start, nextEnd), amount);
                }
                default -> {
                }
            }
            ClientMonthMark mark = marks.get(key);
            items.add(new MonthItemDto(key, mark != null || fromFinance, mark == null && fromFinance,
                    mark != null ? mark.getDoneByName() : null, itemAmount, due));
        }
        return new MonthDto(start, end, items);
    }

    /** Paid with no amount set on the package: any paid income counts. */
    private static boolean covers(BigDecimal paid, BigDecimal needed) {
        if (paid.signum() <= 0) {
            return false;
        }
        return needed == null || paid.compareTo(needed) >= 0;
    }

    private BigDecimal paidIncome(Client client, LocalDate from, LocalDate to) {
        return financeEntryRepository
                .findByOwnerIdAndClientIdAndType(client.getOwnerId(), client.getId(), FinanceEntryType.INCOME)
                .stream()
                .filter(FinanceEntry::isSettled)
                .filter(entry -> !entry.getEntryDate().isBefore(from) && !entry.getEntryDate().isAfter(to))
                .map(FinanceEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The month's items in the order the work happens. Payment items only for the owner. */
    static List<String> itemKeys(Client client, boolean owner) {
        List<String> keys = new ArrayList<>();
        PaymentTerms terms = client.getPaymentTerms();
        if (client.isPkgSmm()) {
            keys.add(PLAN);
        }
        if (client.isPkgShoot()) {
            keys.add(SHOOT);
        }
        if (owner && terms == PaymentTerms.ADVANCE) {
            keys.add(PAYMENT);
        }
        if (owner && terms == PaymentTerms.SPLIT) {
            keys.add(ADVANCE);
        }
        if (client.isPkgTarget()) {
            keys.add(ADS);
        }
        if (client.isPkgSmm()) {
            keys.add(PUBLISHED);
        }
        keys.add(REPORT);
        if (owner && terms == PaymentTerms.SPLIT) {
            keys.add(REST);
        }
        if (owner && terms == PaymentTerms.POSTPAID) {
            keys.add(POSTPAYMENT);
        }
        return keys;
    }

    static LocalDate cycleStart(int day, LocalDate today) {
        YearMonth month = YearMonth.from(today);
        LocalDate thisMonth = dayIn(month, day);
        return today.isBefore(thisMonth) ? dayIn(month.minusMonths(1), day) : thisMonth;
    }

    private static LocalDate dayIn(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }

    private static LocalDate today() {
        return LocalDate.now(KYIV);
    }

    private static boolean owner(SecurityUser currentUser) {
        return RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant();
    }

    private void requireOwner(SecurityUser currentUser) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        if (!owner(currentUser)) {
            throw ApiException.forbidden("Only the agency owner can edit a client");
        }
    }
}
