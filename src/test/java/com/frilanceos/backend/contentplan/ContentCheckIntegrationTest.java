package com.frilanceos.backend.contentplan;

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
import com.frilanceos.backend.common.mail.OutgoingMail;
import com.frilanceos.backend.common.security.JwtService;
import java.time.LocalDate;
import java.time.YearMonth;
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
import org.springframework.boot.test.mock.mockito.MockBean;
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
 * «Перевірка в агенції» end to end: an SMM sends content to the check, can't put it in front of
 * the client herself, the project manager returns it with a comment and then sends it on; the
 * owner picks who checks which format; the client's people approve only their formats; and a
 * freelancer has no such step.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ContentCheckIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.telegram.morning-cron", () -> "-");
        registry.add("app.telegram.event-reminder-cron", () -> "-");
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

    @MockBean
    private OutgoingMail mail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void contentIsCheckedInTheAgencyBeforeTheClientSeesIt() {
        AuthResponse owner = register(WorkMode.AGENCY);
        UUID tenant = jwtService.parse(owner.accessToken()).userId();
        UserAccount smm = member(tenant, Role.SMM, "Лєра");
        UserAccount pm = member(tenant, Role.PROJECT_MANAGER, "Аліна");
        HttpHeaders ownerH = bearer(owner.accessToken());
        HttpHeaders smmH = bearer(jwtService.issueAccessToken(smm));
        HttpHeaders pmH = bearer(jwtService.issueAccessToken(pm));

        String clientId = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", clientBody(List.of(smm.getId())))
                .getBody().get("id");
        String today = LocalDate.now().toString();
        String postId = (String) send(smmH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "REELS", "title", "Новорічний ролик", "scheduledDate", today,
                "status", "DRAFT")).getBody().get("id");

        // The SMM can't put it in front of the client; she sends it to the check.
        assertThat(status(smmH, postId, "REVIEW").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(status(smmH, postId, "CHECK").getStatusCode()).isEqualTo(HttpStatus.OK);

        // The plan tells each person whether the step is on and what they check.
        Map<String, Object> smmPlan = send(smmH, HttpMethod.GET,
                "/api/v1/content-plan?month=" + YearMonth.now(), null).getBody();
        assertThat((Map<String, Object>) smmPlan.get("agencyCheck")).containsEntry("enabled", true)
                .containsEntry("canCheck", List.of());
        Map<String, Object> pmPlan = send(pmH, HttpMethod.GET,
                "/api/v1/content-plan?month=" + YearMonth.now(), null).getBody();
        assertThat((List<String>) ((Map<String, Object>) pmPlan.get("agencyCheck")).get("canCheck"))
                .contains("REELS", "STORIES", "POST");

        // The client doesn't see content under check.
        Map<String, Object> person = send(ownerH, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Олена", "role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true,
                        "canRequest", true, "approveTypes", List.of("POST", "CAROUSEL"))).getBody();
        String token = (String) person.get("token");
        assertThat(person.get("approveTypes")).isEqualTo(List.of("CAROUSEL", "POST"));
        assertThat((List<Object>) cabinet(token).get("posts")).isEmpty();

        // «На сьогодні» shows it to the PM, not to the SMM.
        assertThat(todayKinds(pmH)).contains("CHECK");
        assertThat(todayKinds(smmH)).doesNotContain("CHECK");

        // The SMM can't check; the PM returns it with a comment, then the SMM sends it again.
        assertThat(check(smmH, postId, "APPROVE", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(check(pmH, postId, "RETURN", null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(check(pmH, postId, "RETURN", "Коротше на 5 секунд").getBody()).containsEntry("status", "DRAFT");
        status(smmH, postId, "CHECK");
        assertThat(check(pmH, postId, "APPROVE", null).getBody()).containsEntry("status", "REVIEW");
        ResponseEntity<List> checks = restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/checks"),
                HttpMethod.GET, new HttpEntity<>(smmH), List.class);
        assertThat((List<Map<String, Object>>) checks.getBody()).extracting(row -> row.get("decision"))
                .containsExactly("RETURNED", "APPROVED");
        assertThat(((List<Map<String, Object>>) checks.getBody()).get(0)).containsEntry("by", "Аліна")
                .containsEntry("comment", "Коротше на 5 секунд");

        // Now the client sees it, but Олена approves posts and carousels, not Reels.
        List<Map<String, Object>> posts = (List<Map<String, Object>>) cabinet(token).get("posts");
        assertThat(posts).hasSize(1);
        assertThat(posts.get(0)).containsEntry("canApprove", false);
        assertThat(restTemplate.exchange(url("/api/v1/portal/" + token + "/posts/" + postId + "/decision"),
                HttpMethod.POST, new HttpEntity<>(Map.of("decision", "APPROVE")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // The owner picks who checks Reels: only the owner and Лєра now; Аліна no longer.
        Map<String, Object> settings = send(ownerH, HttpMethod.PUT, "/api/v1/agency/content-check", Map.of(
                "enabled", true, "checkers", Map.of("REELS", List.of(smm.getId().toString())))).getBody();
        assertThat(settings).containsEntry("available", true).containsEntry("enabled", true);
        assertThat((Map<String, Object>) settings.get("checkers"))
                .containsEntry("REELS", List.of(smm.getId().toString()));
        Map<String, Object> pmPlanAfter = send(pmH, HttpMethod.GET,
                "/api/v1/content-plan?month=" + YearMonth.now(), null).getBody();
        assertThat((List<String>) ((Map<String, Object>) pmPlanAfter.get("agencyCheck")).get("canCheck"))
                .doesNotContain("REELS").contains("STORIES");
        // A member can't change it.
        assertThat(send(pmH, HttpMethod.PUT, "/api/v1/agency/content-check", Map.of("enabled", false))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Switched off: anyone sends straight to the client, and there is no check step.
        send(ownerH, HttpMethod.PUT, "/api/v1/agency/content-check", Map.of("enabled", false));
        String second = (String) send(smmH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "POST", "title", "Пост", "scheduledDate", today,
                "status", "DRAFT")).getBody().get("id");
        assertThat(status(smmH, second, "REVIEW").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status(smmH, second, "CHECK").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFreelancerHasNoAgencyCheck() {
        AuthResponse freelancer = register(WorkMode.FREELANCER);
        HttpHeaders h = bearer(freelancer.accessToken());
        String clientId = (String) send(h, HttpMethod.POST, "/api/v1/clients", clientBody(List.of())).getBody()
                .get("id");
        String postId = (String) send(h, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "STORIES", "title", "Сторіс", "scheduledDate",
                LocalDate.now().toString(), "status", "DRAFT")).getBody().get("id");
        assertThat(status(h, postId, "CHECK").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(status(h, postId, "REVIEW").getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> plan = send(h, HttpMethod.GET, "/api/v1/content-plan?month=" + YearMonth.now(), null)
                .getBody();
        assertThat((Map<String, Object>) plan.get("agencyCheck")).containsEntry("enabled", false);
        assertThat(send(h, HttpMethod.GET, "/api/v1/agency/content-check", null).getBody())
                .containsEntry("available", false);
    }

    // ---- helpers ----

    private AuthResponse register(WorkMode mode) {
        return restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "check-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест", mode), AuthResponse.class);
    }

    private UserAccount member(UUID tenant, Role role, String name) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.FULL);
        }
        return userAccountRepository.save(new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), name, role, WorkMode.AGENCY, tenant, UserStatus.ACTIVE, null,
                new MemberAccess(levels)));
    }

    private Map<String, Object> clientBody(List<UUID> staff) {
        return new HashMap<>(Map.of("name", "Готель", "niche", "Ніша", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380501234567", "contactEmail", "hotel@example.com", "stage", "INTRO",
                "assigneeIds", staff.stream().map(UUID::toString).toList()));
    }

    @SuppressWarnings("unchecked")
    private List<String> todayKinds(HttpHeaders h) {
        Map<String, Object> overview = send(h, HttpMethod.GET, "/api/v1/dashboard/overview", null).getBody();
        return ((List<Map<String, Object>>) overview.get("today")).stream().map(item -> (String) item.get("kind"))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cabinet(String token) {
        return restTemplate.getForObject(url("/api/v1/portal/" + token + "?month=" + YearMonth.now()), Map.class);
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> status(HttpHeaders h, String postId, String status) {
        return send(h, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + postId + "/status", Map.of("status", status));
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> check(HttpHeaders h, String postId, String decision, String comment) {
        Map<String, Object> body = new HashMap<>();
        body.put("decision", decision);
        body.put("comment", comment);
        return send(h, HttpMethod.POST, "/api/v1/content-plan/posts/" + postId + "/check", body);
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> send(HttpHeaders h, HttpMethod method, String path, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, h), Map.class);
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
