package com.frilanceos.backend.dashboard;

import com.frilanceos.backend.auth.UserAccountRepository;

import com.frilanceos.backend.auth.UserAccount;

import com.frilanceos.backend.common.security.JwtService;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.ClaimInviteRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.finance.PaymentMethod;
import com.frilanceos.backend.finance.PaymentStatus;
import com.frilanceos.backend.finance.dto.CreateFinanceEntryRequest;
import com.frilanceos.backend.finance.dto.FinanceResponse.FinanceDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Exercises the whole stack (auth -> JWT -> tenant-scoped dashboard read)
 * against a real Postgres container. Requires a local Docker daemon; skip
 * with -DexcludedGroups if none is available (see this repo's README).
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class DashboardOverviewIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private JwtService jwtService;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    /** See TeamIntegrationTest — HttpURLConnection aborts on a 401 carrying a body. */
    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void newFreelancerSeesAnEmptyButWellFormedOverview() {
        RegisterRequest register = new RegisterRequest(
                "freelancer-" + UUID.randomUUID() + "@example.com", "password123", "Тестовий Фрілансер",
                WorkMode.FREELANCER);
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"), register, AuthResponse.class);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());

        ResponseEntity<DashboardOverviewResponse> response = restTemplate.exchange(
                url("/api/v1/dashboard/overview"), org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(headers), DashboardOverviewResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().attentionItems()).isEmpty();
        assertThat(response.getBody().financeSummary().rows()).hasSize(3);
    }

    /**
     * Overview is the one screen every member lands on, and most of it is
     * drawn from sections they may not have been granted. Registering an
     * owner (who is the tenant, so everything is theirs) is what the test
     * above does and it can never catch this — the panels have to be checked
     * as an actual invited member.
     *
     * <p>The revenue hero and the ledger's amounts are the ones that matter:
     * they are finance data sitting on a screen whose Finance panel correctly
     * says "no access" right underneath them.
     */
    @Test
    void aMemberWithoutAGrantGetsNoneOfThatSectionsPanels() {
        AuthResponse owner = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123",
                        "Власниця", WorkMode.AGENCY),
                AuthResponse.class);

        String email = "smm-" + UUID.randomUUID() + "@example.com";
        Map<AppSection, AccessLevel> noneEverywhere = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            noneEverywhere.put(section, AccessLevel.NONE);
        }

        HttpHeaders ownerHeaders = new HttpHeaders();
        ownerHeaders.setBearerAuth(owner.accessToken());
        InviteTeamMemberResponse invite = restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Обмежена СММ", email, Role.SMM, noneEverywhere),
                        ownerHeaders),
                InviteTeamMemberResponse.class).getBody();
        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.inviteToken(), "memberpass1"), AuthResponse.class);

        HttpHeaders memberHeaders = new HttpHeaders();
        memberHeaders.setBearerAuth(member.accessToken());
        DashboardOverviewResponse overview = restTemplate.exchange(url("/api/v1/dashboard/overview"),
                HttpMethod.GET, new HttpEntity<>(memberHeaders), DashboardOverviewResponse.class).getBody();

        assertThat(overview).isNotNull();
        assertThat(overview.revenue()).isNull();
        assertThat(overview.financeSummary().rows()).isEmpty();
        assertThat(overview.financeSummary().scope()).isEqualTo("PERSONAL");
        assertThat(overview.attentionItems()).isEmpty();
        assertThat(overview.contentPlanWeek()).isEmpty();
        // The roster is owner-only, and the workload panel is the roster with
        // load percentages attached.
        assertThat(overview.teamWorkload()).isEmpty();
        assertThat(overview.eventLedger())
                .allSatisfy(entry -> assertThat(entry.amount()).isNull());
    }

    @Test
    void unauthenticatedRequestIsRejected() {
        ResponseEntity<String> response = restTemplate.getForEntity(url("/api/v1/dashboard/overview"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachPersonKeepsTheirOwnOrderOfTheOverviewBlocks() {
        AuthResponse owner = registerOwner();
        AuthResponse member = inviteMember(owner, Role.SMM, fullEverywhere());
        String path = "/api/v1/me/dashboard-order";

        Map<String, Object> empty = restTemplate.exchange(url(path), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), Map.class).getBody();
        assertThat((List<String>) empty.get("order")).isEmpty();

        restTemplate.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(
                Map.of("order", List.of("today", "attention", "today", "revenue")), bearer(owner.accessToken())), Map.class);
        Map<String, Object> saved = restTemplate.exchange(url(path), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), Map.class).getBody();
        assertThat((List<String>) saved.get("order")).containsExactly("today", "attention", "revenue");

        // Somebody else's order is their own.
        Map<String, Object> theirs = restTemplate.exchange(url(path), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), Map.class).getBody();
        assertThat((List<String>) theirs.get("order")).isEmpty();

        assertThat(restTemplate.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(
                Map.of("order", List.of("<script>")), bearer(owner.accessToken())), String.class).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.BAD_REQUEST);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    // ---- Team members never see the agency's money or load ----------------

    private AuthResponse registerOwner() {
        return restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123",
                        "Власниця", WorkMode.AGENCY),
                AuthResponse.class);
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private AuthResponse inviteMember(AuthResponse owner, Role role, Map<AppSection, AccessLevel> access) {
        String email = "member-" + UUID.randomUUID() + "@example.com";
        InviteTeamMemberResponse invite = restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасниця", email, role, access),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class).getBody();
        return restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.inviteToken(), "memberpass1"), AuthResponse.class);
    }

    private DashboardOverviewResponse overviewFor(AuthResponse who) {
        return restTemplate.exchange(url("/api/v1/dashboard/overview"), HttpMethod.GET,
                new HttpEntity<>(bearer(who.accessToken())), DashboardOverviewResponse.class).getBody();
    }

    private Map<AppSection, AccessLevel> fullEverywhere() {
        Map<AppSection, AccessLevel> access = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            access.put(section, AccessLevel.FULL);
        }
        return access;
    }

    /**
     * Even a member the owner granted Finance FULL gets no agency revenue or
     * finance picture on the Overview — only their own pay. The grant opens the
     * register on its own screen; this screen is the owner's view of the business.
     */
    @Test
    void aMemberWithFullFinanceStillSeesOnlyTheirOwnPayOnTheOverview() {
        AuthResponse owner = registerOwner();
        AuthResponse member = inviteMember(owner, Role.SMM, fullEverywhere());

        // The owner files a payout to this member and one to nobody on the team.
        FinanceDto register = restTemplate.exchange(url("/api/v1/finance"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), FinanceDto.class).getBody();
        UUID memberId = UUID.fromString(register.members().get(0).id());
        for (UUID recipient : new UUID[] {memberId, null}) {
            restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                    new HttpEntity<>(new CreateFinanceEntryRequest(FinanceEntryType.PAYOUT,
                            new BigDecimal(recipient != null ? "20000" : "99000"), LocalDate.now(), "Зарплата",
                            null, null, null, PaymentStatus.PAID, PaymentMethod.BANK_TRANSFER, null, null,
                            recipient), bearer(owner.accessToken())), String.class);
        }

        DashboardOverviewResponse overview = overviewFor(member);

        assertThat(overview.revenue()).isNull();
        assertThat(overview.financeSummary().scope()).isEqualTo("PERSONAL");
        assertThat(overview.financeSummary().rows()).extracting(row -> row.label())
                .containsExactly("Виплачено", "Очікує виплати");
        assertThat(overview.financeSummary().rows().get(0).amount()).isEqualByComparingTo("20000");
        // None of the agency's other money — the 99 000 payout — is anywhere in it.
        assertThat(overview.financeSummary().rows())
                .allSatisfy(row -> assertThat(row.amount()).isLessThanOrEqualTo(new BigDecimal("20000")));
        assertThat(overview.eventLedger()).allSatisfy(entry -> {
            assertThat(entry.amount()).isNull();
            assertThat(entry.tag()).isNotEqualTo("MONEY");
        });
    }

    @Test
    void theOwnerKeepsTheAgencyPicture() {
        DashboardOverviewResponse overview = overviewFor(registerOwner());

        assertThat(overview.financeSummary().scope()).isEqualTo("AGENCY");
        assertThat(overview.financeSummary().rows()).hasSize(3);
    }

    /** «Ціль на місяць»: the bars on the overview fill against the owner's goal and tax share. */
    @Test
    @SuppressWarnings("unchecked")
    void theOwnersMonthlyGoalSetsWhatTheFinanceBarsMeasure() {
        AuthResponse owner = registerOwner();
        assertThat(overviewFor(owner).financeSummary().goalSet()).isFalse();
        restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST, new HttpEntity<>(Map.of(
                "type", "INCOME", "amount", 40000, "entryDate", java.time.LocalDate.now().toString(),
                "title", "Оплата", "paymentMethod", "BANK_TRANSFER", "paymentStatus", "PAID"),
                bearer(owner.accessToken())), String.class);

        Map<String, Object> goal = restTemplate.exchange(url("/api/v1/finance/goal"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("revenueGoal", 100000, "taxPercent", 5), bearer(owner.accessToken())),
                Map.class).getBody();
        assertThat(goal.get("since")).isEqualTo(java.time.YearMonth.now(java.time.ZoneId.of("Europe/Kyiv")).toString());

        DashboardOverviewResponse.FinanceSummary summary = overviewFor(owner).financeSummary();
        assertThat(summary.goalSet()).isTrue();
        DashboardOverviewResponse.FinanceRowDto income = summary.rows().get(0);
        assertThat(income.percentOfGoal()).isEqualTo(40);
        assertThat(income.target()).isEqualByComparingTo("100000");
        // 5% of 40 000 is the tax reserve to set aside this month.
        assertThat(summary.rows().get(2).target()).isEqualByComparingTo("2000");

        AuthResponse member = inviteMember(owner, Role.PROJECT_MANAGER, fullEverywhere());
        assertThat(restTemplate.exchange(url("/api/v1/finance/goal"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("revenueGoal", 1), bearer(member.accessToken())), String.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    /** The tax helper: a ФОП status makes the tax reserve its own sum of single tax, levy and ЄСВ. */
    @Test
    @SuppressWarnings("unchecked")
    void aFopStatusWorksOutTheTaxReserve() {
        AuthResponse owner = registerOwner();
        restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST, new HttpEntity<>(Map.of(
                "type", "INCOME", "amount", 40000, "entryDate", java.time.LocalDate.now().toString(),
                "title", "Оплата", "paymentMethod", "BANK_TRANSFER", "paymentStatus", "PAID"),
                bearer(owner.accessToken())), String.class);

        Map<String, Object> profile = restTemplate.exchange(url("/api/v1/finance/tax"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("status", "FOP3"), bearer(owner.accessToken())), Map.class).getBody();
        java.math.BigDecimal expected = com.frilanceos.backend.finance.TaxRules.monthTax(
                com.frilanceos.backend.finance.TaxRules.Status.FOP3, java.time.YearMonth.now(),
                new java.math.BigDecimal("40000")).total();
        assertThat(new java.math.BigDecimal(profile.get("total").toString())).isEqualByComparingTo(expected);
        assertThat((List<Object>) profile.get("deadlines")).isNotEmpty();
        assertThat(profile.get("schedule")).isEqualTo("MONTHLY");
        Map<String, Object> quarterly = restTemplate.exchange(url("/api/v1/finance/tax"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("status", "FOP3", "schedule", "QUARTERLY"), bearer(owner.accessToken())),
                Map.class).getBody();
        assertThat(quarterly.get("schedule")).isEqualTo("QUARTERLY");
        assertThat(overviewFor(owner).financeSummary().rows().get(2).target()).isEqualByComparingTo(expected);

        assertThat(restTemplate.exchange(url("/api/v1/finance/tax"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("status", "LLC"), bearer(owner.accessToken())), String.class)
                .getStatusCode().value()).isEqualTo(400);
        AuthResponse member = inviteMember(owner, Role.PROJECT_MANAGER, fullEverywhere());
        assertThat(restTemplate.exchange(url("/api/v1/finance/tax"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), String.class).getStatusCode().value()).isEqualTo(403);
    }

    /** Diana, Dec 24: the register grew forever, and an event half a year ahead sat on top. */
    @Test
    @SuppressWarnings("unchecked")
    void theEventRegisterShowsOneMonthAtATime() {
        AuthResponse owner = registerOwner();
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Kyiv"));
        java.time.LocalDate later = today.plusMonths(5).withDayOfMonth(10);
        for (var event : List.of(Map.of("title", "Зйомка зараз", "date", today.toString()),
                Map.of("title", "Зйомка влітку", "date", later.toString()))) {
            Map<String, Object> body = new java.util.HashMap<>(event);
            body.put("kind", "SHOOT");
            body.put("time", "12:00");
            assertThat(restTemplate.exchange(url("/api/v1/events"), HttpMethod.POST,
                    new HttpEntity<>(body, bearer(owner.accessToken())), String.class).getStatusCode().is2xxSuccessful())
                    .isTrue();
        }

        assertThat(overviewFor(owner).eventLedger()).extracting(DashboardOverviewResponse.LedgerEntryDto::description)
                .anyMatch(text -> text.contains("Зйомка зараз"))
                .noneMatch(text -> text.contains("Зйомка влітку"));
        List<Map<String, Object>> summer = restTemplate.exchange(
                url("/api/v1/dashboard/events?month=" + java.time.YearMonth.from(later)), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), List.class).getBody();
        assertThat(summer).extracting(row -> (String) row.get("description"))
                .anyMatch(text -> text.contains("Зйомка влітку"))
                .noneMatch(text -> text.contains("Зйомка зараз"));
        assertThat(restTemplate.exchange(url("/api/v1/dashboard/events?month=bad"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), String.class).getStatusCode().value()).isEqualTo(400);
    }

    /** Diana, Dec 24: the load showed 0 clients for everyone though she had staffed them. */
    @Test
    void teamLoadCountsTheClientsEachPersonIsStaffedOn() {
        AuthResponse owner = registerOwner();
        inviteMember(owner, Role.SMM, fullEverywhere());
        inviteMember(owner, Role.SMM, fullEverywhere());
        UUID tenant = jwtService.parse(owner.accessToken()).userId();
        List<UserAccount> team = userAccountRepository.findByAgencyOwnerId(tenant);
        UUID busy = team.get(0).getId();
        UUID calm = team.get(1).getId();
        for (List<UUID> staff : List.of(List.of(busy), List.of(busy, calm), List.of(busy))) {
            restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST, new HttpEntity<>(Map.of(
                    "name", "Клієнт " + UUID.randomUUID(), "status", "ACTIVE", "contactName", "Олена",
                    "contactPhone", "+380000000000", "contactEmail", "c@example.com",
                    "assigneeIds", staff.stream().map(UUID::toString).toList()), bearer(owner.accessToken())), Map.class);
        }

        List<DashboardOverviewResponse.TeamMemberDto> load = overviewFor(owner).teamWorkload();
        assertThat(load).extracting(DashboardOverviewResponse.TeamMemberDto::clientCount).containsExactly(3, 1);
        // No norm yet: nothing to measure against.
        assertThat(load).extracting(DashboardOverviewResponse.TeamMemberDto::clientNorm).containsOnlyNulls();

        // The owner sets each person's norm; the bar is measured against it, and may go past 100%.
        for (var norm : List.of(Map.entry(busy, 2), Map.entry(calm, 4))) {
            assertThat(restTemplate.exchange(url("/api/v1/team/" + norm.getKey() + "/norm"), HttpMethod.PATCH,
                    new HttpEntity<>(Map.of("norm", norm.getValue()), bearer(owner.accessToken())), Map.class)
                    .getStatusCode().is2xxSuccessful()).isTrue();
        }
        load = overviewFor(owner).teamWorkload();
        assertThat(load).extracting(DashboardOverviewResponse.TeamMemberDto::loadPercent).containsExactly(150, 25);
        assertThat(load).extracting(DashboardOverviewResponse.TeamMemberDto::clientNorm).containsExactly(2, 4);
        assertThat(restTemplate.exchange(url("/api/v1/team/" + busy + "/norm"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("norm", 0), bearer(owner.accessToken())), String.class).getStatusCode().value())
                .isEqualTo(400);
    }

    /** Team load is the owner's; the team sees their own tasks, not each other's load. */
    @Test
    void onlyTheOwnerSeesTeamWorkload() {
        AuthResponse owner = registerOwner();
        AuthResponse pm = inviteMember(owner, Role.PROJECT_MANAGER, fullEverywhere());
        AuthResponse smm = inviteMember(owner, Role.SMM, fullEverywhere());
        AuthResponse targetolog = inviteMember(owner, Role.TARGETOLOGIST, fullEverywhere());

        assertThat(overviewFor(owner).teamWorkload()).isNotEmpty();
        assertThat(overviewFor(pm).teamWorkload()).isEmpty();
        assertThat(overviewFor(smm).teamWorkload()).isEmpty();
        assertThat(overviewFor(targetolog).teamWorkload()).isEmpty();
    }

    /** «+» → «Подія»: a team member adds a shoot; everyone sees it in the ledger and in «На сьогодні». */
    @Test
    void aMemberAddsAnEventThatTheTeamSeesAndOnlyTheAuthorOrOwnerCanDelete() {
        AuthResponse owner = registerOwner();
        AuthResponse smm = inviteMember(owner, Role.SMM, fullEverywhere());
        AuthResponse pm = inviteMember(owner, Role.PROJECT_MANAGER, fullEverywhere());
        LocalDate tomorrow = LocalDate.now(java.time.ZoneId.of("Europe/Kyiv")).plusDays(1);

        ResponseEntity<Map> created = restTemplate.exchange(url("/api/v1/events"), HttpMethod.POST,
                new HttpEntity<>(Map.of("title", "Фотосесія для кав'ярні", "kind", "SHOOT",
                        "date", tomorrow.toString(), "time", "14:30"), bearer(smm.accessToken())), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = (String) created.getBody().get("id");

        DashboardOverviewResponse forOwner = overviewFor(owner);
        assertThat(forOwner.eventLedger()).anySatisfy(entry -> {
            assertThat(entry.description()).isEqualTo("Фотосесія для кав'ярні");
            assertThat(entry.tag()).isEqualTo("EVENT");
            assertThat(entry.kind()).isEqualTo("SHOOT");
            assertThat(entry.time()).isEqualTo("14:30");
            assertThat(entry.date()).isEqualTo(tomorrow);
            assertThat(entry.canDelete()).isTrue();
        });
        assertThat(forOwner.today()).anySatisfy(item -> {
            assertThat(item.kind()).isEqualTo("EVENT");
            assertThat(item.when()).isEqualTo("TOMORROW");
            assertThat(item.time()).isEqualTo("14:30");
        });
        assertThat(overviewFor(pm).eventLedger()).anySatisfy(entry -> {
            assertThat(entry.tag()).isEqualTo("EVENT");
            assertThat(entry.canDelete()).isFalse();
        });

        ResponseEntity<String> byPm = restTemplate.exchange(url("/api/v1/events/" + id), HttpMethod.DELETE,
                new HttpEntity<>(bearer(pm.accessToken())), String.class);
        assertThat(byPm.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<String> byAuthor = restTemplate.exchange(url("/api/v1/events/" + id), HttpMethod.DELETE,
                new HttpEntity<>(bearer(smm.accessToken())), String.class);
        assertThat(byAuthor.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(overviewFor(owner).eventLedger()).noneMatch(entry -> "EVENT".equals(entry.tag()));
    }
}
