package com.frilanceos.backend.finance;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.MemberAccess;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStage;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.common.security.JwtService;
import com.frilanceos.backend.finance.dto.CreateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceEntryDto;
import com.frilanceos.backend.finance.dto.FinanceResponse.MySalaryDto;
import com.frilanceos.backend.finance.dto.UpdatePaymentStatusRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * FR-09 against a real Postgres container: tenant isolation (NFR-04), the
 * per-member Finance grant, and the round trip of the fields V15 added.
 * Requires a local Docker daemon; see this repo's README if none is available.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FinanceIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    /** The payment-status endpoint is PATCH, which the default factory cannot issue. */
    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private FinanceEntryRepository financeEntryRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private AuthResponse registerAgencyOwner() {
        RegisterRequest register = new RegisterRequest(
                "owner-" + UUID.randomUUID() + "@example.com", "password123", "Тестова Власниця", WorkMode.AGENCY);
        return restTemplate.postForObject(url("/api/v1/auth/register"), register, AuthResponse.class);
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private UUID tenantOf(AuthResponse auth) {
        return jwtService.parse(auth.accessToken()).userId();
    }

    /** A member of {@code ownerId}'s tenant with one Finance grant and everything else NONE. */
    private String memberToken(UUID ownerId, Role role, AccessLevel financeLevel) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.NONE);
        }
        levels.put(AppSection.FINANCE, financeLevel);

        UserAccount member = new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Тестова Учасниця", role, WorkMode.AGENCY, ownerId,
                UserStatus.ACTIVE, null, new MemberAccess(levels));
        userAccountRepository.save(member);
        return jwtService.issueAccessToken(member);
    }

    private Client saveClient(UUID ownerId, String name) {
        return clientRepository.save(new Client(ownerId, name, "Ніша", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.INTRO));
    }

    private FinanceEntry saveEntry(UUID ownerId, FinanceEntryType type, String amount, LocalDate date,
                                    String title, PaymentStatus status, LocalDate dueDate) {
        return financeEntryRepository.save(new FinanceEntry(ownerId, type, new BigDecimal(amount), "UAH",
                date, title, null, null, null, null, status, PaymentMethod.INVOICE, dueDate, null));
    }

    private ResponseEntity<FinanceDto> getFinance(String token, String query) {
        return restTemplate.exchange(url("/api/v1/finance" + query), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), FinanceDto.class);
    }

    private LocalDate dayThisMonth(int day) {
        return YearMonth.now().atDay(day);
    }

    /** NFR-04, on the table V15 extended: one tenant's register is never another's. */
    @Test
    void ownerSeesOnlyTheirOwnTenantsRegister() {
        AuthResponse ownerA = registerAgencyOwner();
        AuthResponse ownerB = registerAgencyOwner();
        saveEntry(tenantOf(ownerA), FinanceEntryType.INCOME, "32000", dayThisMonth(2),
                "Рахунок A", PaymentStatus.PAID, null);

        FinanceDto registerA = getFinance(ownerA.accessToken(), "").getBody();
        FinanceDto registerB = getFinance(ownerB.accessToken(), "").getBody();

        assertThat(registerA.entries()).extracting(FinanceEntryDto::title).containsExactly("Рахунок A");
        assertThat(registerA.summary().income()).isEqualByComparingTo("32000");
        assertThat(registerB.entries()).isEmpty();
        assertThat(registerB.summary().income()).isEqualByComparingTo("0");
    }

    /** The grant is the whole gate on this module — a member without it gets a 403, not an empty month. */
    @Test
    void aMemberWithoutTheFinanceGrantCannotOpenTheRegister() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        saveEntry(ownerId, FinanceEntryType.INCOME, "32000", dayThisMonth(2), "Рахунок",
                PaymentStatus.PAID, null);
        String noAccess = memberToken(ownerId, Role.SMM, AccessLevel.NONE);

        assertThat(getFinance(noAccess, "").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /**
     * The user's decision for this module: the Finance grant is agency-wide,
     * not row-scoped by client staffing the way Clients and the content plan
     * are. See ../freelance-all/new-requirements.md #26.
     */
    @Test
    void aMemberWithTheFinanceGrantSeesTheWholeAgencyPicture() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        saveEntry(ownerId, FinanceEntryType.INCOME, "32000", dayThisMonth(2), "Чужий рахунок",
                PaymentStatus.PAID, null);
        // Staffed on nothing at all, and still entitled to the register.
        String member = memberToken(ownerId, Role.SMM, AccessLevel.READ);

        FinanceDto register = getFinance(member, "").getBody();

        assertThat(register.entries()).extracting(FinanceEntryDto::title).containsExactly("Чужий рахунок");
    }

    /** READ opens the section; it does not let anybody write in it. */
    @Test
    void readOnlyAccessCannotCreateAnOperation() {
        AuthResponse owner = registerAgencyOwner();
        String reader = memberToken(tenantOf(owner), Role.SMM, AccessLevel.READ);

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/finance/entries"),
                HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.EXPENSE,
                        new BigDecimal("3400"), LocalDate.now(), "Meta Ads", null, null, null, null,
                        PaymentMethod.AGENCY_CARD, null, null, null), bearer(reader)),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** A freelancer has no team: «Виплата команді» is refused, an ordinary expense is not. */
    @Test
    void aFreelancerCannotFileAPayout() {
        AuthResponse freelancer = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("solo-" + UUID.randomUUID() + "@example.com", "password123", "Соло",
                        WorkMode.FREELANCER), AuthResponse.class);

        ResponseEntity<String> payout = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.PAYOUT, new BigDecimal("1000"),
                        LocalDate.now(), "Зарплата", null, null, null, PaymentStatus.PAID,
                        PaymentMethod.BANK_TRANSFER, null, null, null), bearer(freelancer.accessToken())),
                String.class);
        assertThat(payout.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<String> expense = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.EXPENSE, new BigDecimal("3400"),
                        LocalDate.now(), "Meta Ads", null, null, null, null,
                        PaymentMethod.AGENCY_CARD, null, null, null), bearer(freelancer.accessToken())),
                String.class);
        assertThat(expense.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** Every field V15 added survives the round trip through Postgres. */
    @Test
    void anInvoiceRoundTripsWithItsClientDatesAndNumber() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "MUSE'23");

        FinanceEntryDto created = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.INCOME,
                        new BigDecimal("41000"), dayThisMonth(3), "MUSE'23 — рахунок #0144",
                        "Таргетована реклама", client.getId(), null, PaymentStatus.PENDING,
                        PaymentMethod.INVOICE, dayThisMonth(3).plusDays(7), "0144", null),
                        bearer(owner.accessToken())),
                FinanceEntryDto.class).getBody();

        assertThat(created.clientName()).isEqualTo("MUSE'23");
        assertThat(created.invoiceNumber()).isEqualTo("0144");
        assertThat(created.paymentStatus()).isEqualTo("PENDING");
        assertThat(created.direction()).isEqualTo("IN");

        FinanceDto register = getFinance(owner.accessToken(), "").getBody();
        assertThat(register.entries()).extracting(FinanceEntryDto::invoiceNumber).containsExactly("0144");
        // Sent is not received: it is in the table and not in the total.
        assertThat(register.summary().income()).isEqualByComparingTo("0");
    }

    /** The drawer's stepper — and the total that only moves once the money did. */
    @Test
    void markingAnInvoicePaidMovesItIntoTheIncomeTotal() {
        AuthResponse owner = registerAgencyOwner();
        FinanceEntry pending = saveEntry(tenantOf(owner), FinanceEntryType.INCOME, "41000",
                dayThisMonth(3), "Рахунок #0144", PaymentStatus.PENDING, dayThisMonth(3).plusDays(7));

        ResponseEntity<FinanceEntryDto> updated = restTemplate.exchange(
                url("/api/v1/finance/entries/" + pending.getId() + "/payment-status"), HttpMethod.PATCH,
                new HttpEntity<>(new UpdatePaymentStatusRequest(PaymentStatus.PAID), bearer(owner.accessToken())),
                FinanceEntryDto.class);

        assertThat(updated.getBody().paymentStatus()).isEqualTo("PAID");
        assertThat(getFinance(owner.accessToken(), "").getBody().summary().income())
                .isEqualByComparingTo("41000");
    }

    /**
     * An overdue receivable stays in front of the owner after the month it was
     * issued in has ended — the mockup's «28 черв» row in a July table.
     */
    @Test
    void anOverdueInvoiceFromLastMonthIsCarriedIntoThisMonthsRegister() {
        AuthResponse owner = registerAgencyOwner();
        YearMonth lastMonth = YearMonth.now().minusMonths(1);
        saveEntry(tenantOf(owner), FinanceEntryType.INCOME, "18000", lastMonth.atDay(28),
                "Рахунок #0143", PaymentStatus.PENDING, LocalDate.now().minusDays(2));

        FinanceDto register = getFinance(owner.accessToken(), "").getBody();

        assertThat(register.entries()).hasSize(1);
        assertThat(register.entries().get(0).overdue()).isTrue();
        assertThat(register.entries().get(0).carriedOver()).isTrue();
        assertThat(register.summary().overdueReceivable()).isEqualByComparingTo("18000");
    }

    /** A client id from outside the tenant is not a filter, it is a 404. */
    @Test
    void filteringByAnotherTenantsClientIsNotFound() {
        AuthResponse ownerA = registerAgencyOwner();
        AuthResponse ownerB = registerAgencyOwner();
        Client clientOfB = saveClient(tenantOf(ownerB), "Клієнт B");

        assertThat(getFinance(ownerA.accessToken(), "?clientId=" + clientOfB.getId()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ---- «Моя зп» ----------------------------------------------------------

    private UserAccount saveMember(UUID ownerId, String fullName, AccessLevel financeLevel) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.NONE);
        }
        levels.put(AppSection.FINANCE, financeLevel);
        return userAccountRepository.save(new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), fullName, Role.SMM, WorkMode.AGENCY, ownerId,
                UserStatus.ACTIVE, null, new MemberAccess(levels)));
    }

    private ResponseEntity<MySalaryDto> getMySalary(String token) {
        return restTemplate.exchange(url("/api/v1/finance/my-salary"), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), MySalaryDto.class);
    }

    private void payTo(String ownerToken, UUID recipient, String amount) {
        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.PAYOUT, new BigDecimal(amount),
                        dayThisMonth(1), "Зарплата", null, null, null, PaymentStatus.PAID,
                        PaymentMethod.BANK_TRANSFER, null, null, recipient), bearer(ownerToken)),
                String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** The point of the feature: two members, each sees their own line and not the other's. */
    @Test
    void eachMemberSeesOnlyTheirOwnSalaryEvenWithoutAFinanceGrant() {
        AuthResponse owner = registerAgencyOwner();
        UserAccount oksana = saveMember(tenantOf(owner), "Оксана", AccessLevel.NONE);
        UserAccount ivan = saveMember(tenantOf(owner), "Іван", AccessLevel.NONE);
        payTo(owner.accessToken(), oksana.getId(), "20000");
        payTo(owner.accessToken(), ivan.getId(), "31000");

        MySalaryDto mine = getMySalary(jwtService.issueAccessToken(oksana)).getBody();
        MySalaryDto his = getMySalary(jwtService.issueAccessToken(ivan)).getBody();

        assertThat(mine.paidTotal()).isEqualByComparingTo("20000");
        assertThat(mine.payments()).hasSize(1);
        assertThat(his.paidTotal()).isEqualByComparingTo("31000");
        assertThat(his.payments()).hasSize(1);

        // Without the grant, the agency-wide register stays closed to them.
        assertThat(getFinance(jwtService.issueAccessToken(oksana), "").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void anotherAgencysMemberCannotBeAddressedAndSeesNothingOfOurs() {
        AuthResponse ownerA = registerAgencyOwner();
        AuthResponse ownerB = registerAgencyOwner();
        UserAccount memberOfB = saveMember(tenantOf(ownerB), "Чужа", AccessLevel.NONE);
        UserAccount memberOfA = saveMember(tenantOf(ownerA), "Своя", AccessLevel.NONE);
        payTo(ownerA.accessToken(), memberOfA.getId(), "9000");

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.PAYOUT, new BigDecimal("1000"),
                        dayThisMonth(1), "Зарплата", null, null, null, PaymentStatus.PAID,
                        PaymentMethod.BANK_TRANSFER, null, null, memberOfB.getId()),
                        bearer(ownerA.accessToken())), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(getMySalary(jwtService.issueAccessToken(memberOfB)).getBody().payments()).isEmpty();
    }

    /** «Повторити на наступний місяць»: a project's lines move into next month as not paid, once. */
    @Test
    void aProjectsMonthRepeatsIntoTheNextAsUnpaidAndOnlyOnce() {
        AuthResponse owner = registerAgencyOwner();
        UUID tenant = tenantOf(owner);
        Client client = saveClient(tenant, "Преміум Буковель");
        YearMonth month = YearMonth.of(2026, 12);
        for (Object[] line : new Object[][] {
                {FinanceEntryType.INCOME, "21000", "SMM за грудень"},
                {FinanceEntryType.EXPENSE, "3000", "Фотограф"},
                {FinanceEntryType.TAX, "1050", "Податки 5%"}}) {
            financeEntryRepository.save(new FinanceEntry(tenant, (FinanceEntryType) line[0], new BigDecimal((String) line[1]),
                    "UAH", month.atDay(31), (String) line[2], null, client.getId(), client.getName(), null,
                    PaymentStatus.PAID, PaymentMethod.INVOICE, null, null));
        }
        // Another client's line stays where it is.
        financeEntryRepository.save(new FinanceEntry(tenant, FinanceEntryType.INCOME, new BigDecimal("9000"), "UAH",
                month.atDay(5), "Інший клієнт", null, saveClient(tenant, "Віче").getId(), "Віче", null,
                PaymentStatus.PAID, PaymentMethod.INVOICE, null, null));

        Map<String, Object> body = new java.util.HashMap<>();
        body.put("clientId", client.getId().toString());
        body.put("month", "2026-12");
        ResponseEntity<Map> first = restTemplate.exchange(url("/api/v1/finance/repeat"), HttpMethod.POST,
                new HttpEntity<>(body, bearer(owner.accessToken())), Map.class);
        assertThat(first.getBody().get("month")).isEqualTo("2027-01");
        assertThat(first.getBody().get("created")).isEqualTo(3);

        ResponseEntity<Map> again = restTemplate.exchange(url("/api/v1/finance/repeat"), HttpMethod.POST,
                new HttpEntity<>(body, bearer(owner.accessToken())), Map.class);
        assertThat(again.getBody().get("created")).isEqualTo(0);

        FinanceDto january = getFinance(owner.accessToken(), "?month=2027-01").getBody();
        assertThat(january.entries()).hasSize(3).allSatisfy(entry -> {
            assertThat(entry.paymentStatus()).isEqualTo("PENDING");
            assertThat(entry.clientId()).isEqualTo(client.getId().toString());
            assertThat(entry.entryDate()).isEqualTo(LocalDate.of(2027, 1, 31));
        });
    }
}
