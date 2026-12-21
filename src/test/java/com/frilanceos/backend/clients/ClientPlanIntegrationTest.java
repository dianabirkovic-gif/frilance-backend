package com.frilanceos.backend.clients;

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
import com.frilanceos.backend.clients.dto.ClientPlanResponse;
import com.frilanceos.backend.clients.dto.ClientPlanResponse.MonthItemDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientDetailDto;
import com.frilanceos.backend.common.security.JwtService;
import java.util.EnumMap;
import java.util.HashMap;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The client card's path, package and month of work: the month's checklist follows the package,
 * payment items are the owner's alone and tick themselves from «Фінанси», and a member ticks
 * the work items of clients they're staffed on.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ClientPlanIntegrationTest {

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
    @Autowired
    private UserAccountRepository userAccountRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    // ---- Helpers -----------------------------------------------------------

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private AuthResponse registerOwner() {
        return restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123", "Власниця",
                        WorkMode.AGENCY),
                AuthResponse.class);
    }

    private UUID tenantOf(AuthResponse owner) {
        return jwtService.parse(owner.accessToken()).userId();
    }

    private UserAccount member(UUID ownerId, String name, AccessLevel clients) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.NONE);
        }
        levels.put(AppSection.CLIENTS, clients);
        return userAccountRepository.save(new UserAccount("m-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), name, Role.SMM, WorkMode.AGENCY, ownerId,
                UserStatus.ACTIVE, null, new MemberAccess(levels)));
    }

    private String token(UserAccount account) {
        return jwtService.issueAccessToken(account);
    }

    private Map<String, Object> clientPayload(String name, List<String> assigneeIds, Integer serviceCost) {
        Map<String, Object> payload = new HashMap<>(Map.of(
                "name", name, "niche", "Ніша", "status", "ACTIVE", "contactName", "Ігор",
                "contactPhone", "+380501234567", "contactEmail", "igor@example.com", "stage", "INTRO",
                "assigneeIds", assigneeIds));
        if (serviceCost != null) {
            payload.put("serviceCost", serviceCost);
        }
        return payload;
    }

    private ClientDetailDto createClient(AuthResponse owner, List<UserAccount> staff, Integer serviceCost) {
        return restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(clientPayload("Преміум", staff.stream().map(a -> a.getId().toString()).toList(),
                        serviceCost), bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();
    }

    private ResponseEntity<ClientPlanResponse> plan(String token, String clientId) {
        return restTemplate.exchange(url("/api/v1/clients/" + clientId + "/plan"), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), ClientPlanResponse.class);
    }

    private ResponseEntity<ClientPlanResponse> put(String token, String clientId, String what, Object body) {
        return restTemplate.exchange(url("/api/v1/clients/" + clientId + "/" + what), HttpMethod.PUT,
                new HttpEntity<>(body, bearer(token)), ClientPlanResponse.class);
    }

    private ResponseEntity<ClientPlanResponse> mark(String token, String clientId, String key, boolean done) {
        return restTemplate.exchange(url("/api/v1/clients/" + clientId + "/month/marks"), HttpMethod.POST,
                new HttpEntity<>(Map.of("key", key, "done", done), bearer(token)), ClientPlanResponse.class);
    }

    private static List<String> keys(ClientPlanResponse plan) {
        return plan.month().items().stream().map(MonthItemDto::key).toList();
    }

    private static MonthItemDto item(ClientPlanResponse plan, String key) {
        return plan.month().items().stream().filter(i -> i.key().equals(key)).findFirst().orElseThrow();
    }

    private static Map<String, Object> pkg(boolean target, String terms, int day, int amount) {
        Map<String, Object> body = new HashMap<>();
        body.put("smm", true);
        body.put("shoot", true);
        body.put("target", target);
        body.put("postsPerMonth", 12);
        body.put("storiesPerMonth", 20);
        body.put("reelsPerMonth", 4);
        body.put("paymentTerms", terms);
        body.put("cycleStartDay", day);
        body.put("monthlyAmount", amount);
        return body;
    }

    @Test
    void theMonthFollowsThePackageAndPaymentsAreTheOwnersAndTickFromFinance() {
        AuthResponse owner = registerOwner();
        UserAccount smm = member(tenantOf(owner), "Лєра", AccessLevel.FULL);
        String clientId = createClient(owner, List.of(smm), 21000).id();

        ClientPlanResponse fresh = plan(owner.accessToken(), clientId).getBody();
        assertThat(fresh.stage()).isEqualTo("INTRO");
        assertThat(keys(fresh)).containsExactly("PLAN", "PAYMENT", "PUBLISHED", "REPORT");

        ResponseEntity<ClientPlanResponse> saved =
                put(owner.accessToken(), clientId, "package", pkg(false, "SPLIT", 20, 21000));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        ClientPlanResponse split = saved.getBody();
        assertThat(keys(split)).containsExactly("PLAN", "SHOOT", "ADVANCE", "PUBLISHED", "REPORT", "REST");
        assertThat(split.month().start().getDayOfMonth()).isEqualTo(20);
        assertThat(split.month().end().getDayOfMonth()).isEqualTo(19);
        assertThat(item(split, "ADVANCE").amount()).isEqualByComparingTo("10500");

        // Half the month's money paid in «Фінанси» ticks the advance, not the rest.
        Map<String, Object> income = new HashMap<>(Map.of("type", "INCOME", "amount", 10500,
                "entryDate", split.month().start().toString(), "title", "Аванс", "clientId", clientId,
                "paymentMethod", "CARD", "paymentStatus", "PAID"));
        assertThat(restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(income, bearer(owner.accessToken())), String.class).getStatusCode().is2xxSuccessful())
                .isTrue();
        ClientPlanResponse paid = plan(owner.accessToken(), clientId).getBody();
        assertThat(item(paid, "ADVANCE").done()).isTrue();
        assertThat(item(paid, "ADVANCE").fromFinance()).isTrue();
        assertThat(item(paid, "REST").done()).isFalse();

        // With targeting on, the ads item appears.
        assertThat(keys(put(owner.accessToken(), clientId, "package", pkg(true, "POSTPAID", 1, 21000)).getBody()))
                .containsExactly("PLAN", "SHOOT", "ADS", "PUBLISHED", "REPORT", "POSTPAYMENT");

        // The member sees the work, not the money, and ticks the work.
        ClientPlanResponse seen = plan(token(smm), clientId).getBody();
        assertThat(keys(seen)).containsExactly("PLAN", "SHOOT", "ADS", "PUBLISHED", "REPORT");
        assertThat(seen.pkg().monthlyAmount()).isNull();
        assertThat(seen.pkg().paymentTerms()).isNull();
        ClientPlanResponse ticked = mark(token(smm), clientId, "PLAN", true).getBody();
        assertThat(item(ticked, "PLAN").done()).isTrue();
        assertThat(item(ticked, "PLAN").doneBy()).isEqualTo("Лєра");
        assertThat(item(mark(token(smm), clientId, "PLAN", false).getBody(), "PLAN").done()).isFalse();
        assertThat(mark(token(smm), clientId, "POSTPAYMENT", true).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(put(token(smm), clientId, "package", pkg(false, "ADVANCE", 1, 1)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(put(token(smm), clientId, "stage", Map.of("stage", "ACTIVE")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // The owner moves the client along the path.
        assertThat(put(owner.accessToken(), clientId, "stage", Map.of("stage", "ACTIVE")).getBody().stage())
                .isEqualTo("ACTIVE");
        assertThat(mark(owner.accessToken(), clientId, "NOPE", true).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aMemberNotOnTheClientCannotSeeItsMonth() {
        AuthResponse owner = registerOwner();
        UserAccount other = member(tenantOf(owner), "Іра", AccessLevel.FULL);
        String clientId = createClient(owner, List.of(), 21000).id();
        assertThat(plan(token(other), clientId).getStatusCode()).isIn(HttpStatus.NOT_FOUND, HttpStatus.FORBIDDEN);
    }
}
