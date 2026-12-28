package com.frilanceos.backend.account;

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
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import com.frilanceos.backend.common.security.JwtService;
import com.frilanceos.backend.common.storage.FileStorage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** «Видалити акаунт»: closed at once, purged after the retention period (Apple 5.1.1(v), terms §9). */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class AccountDeletionIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.telegram.morning-cron", () -> "-");
        registry.add("app.telegram.event-reminder-cron", () -> "-");
        registry.add("app.account.purge-cron", () -> "-");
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

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FileStorage fileStorage;

    @Autowired
    private AccountDeletionService deletionService;

    @MockBean
    private OutgoingMail mail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void anOwnerDeletesTheWholeWorkspace() {
        String email = "owner-" + UUID.randomUUID() + "@example.com";
        AuthResponse owner = register(email);
        UUID tenant = jwtService.parse(owner.accessToken()).userId();
        UserAccount smm = member(tenant, "Лєра");
        HttpHeaders ownerH = bearer(owner.accessToken());
        HttpHeaders smmH = bearer(jwtService.issueAccessToken(smm));

        String clientId = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", clientBody(List.of(smm.getId())))
                .getBody().get("id");
        String token = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Олена", "role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true,
                        "canRequest", true, "approveTypes", List.of("POST"))).getBody().get("token");
        assertThat(upload(ownerH, clientId).getStatusCode()).isEqualTo(HttpStatus.OK);
        String storedKey = jdbc.queryForObject("SELECT storage_key FROM client_file WHERE owner_id = ?",
                String.class, tenant);
        assertThat(fileStorage.load(storedKey).exists()).isTrue();
        assertThat(cabinetStatus(token)).isEqualTo(HttpStatus.OK);

        // The password is asked again, and a wrong one changes nothing.
        ResponseEntity<Map> wrong = send(ownerH, HttpMethod.POST, "/api/v1/account/delete", Map.of("password", "nope"));
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(wrong.getBody()).containsEntry("code", "WRONG_PASSWORD");
        assertThat(meStatus(ownerH)).isEqualTo(HttpStatus.OK);

        assertThat(send(ownerH, HttpMethod.POST, "/api/v1/account/delete", Map.of("password", "password123"))
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Closed at once for everyone in it, the clients' cabinets included.
        assertThat(meStatus(ownerH)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(meStatus(smmH)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(cabinetStatus(token)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.postForEntity(url("/api/v1/auth/login"), new LoginRequest(email, "password123"),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // The address is free to start again.
        assertThat(restTemplate.postForEntity(url("/api/v1/auth/register"),
                new RegisterRequest(email, "password456", "Нова", WorkMode.FREELANCER), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UserAccount closed = userAccountRepository.findById(tenant).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(UserStatus.DELETED);
        assertThat(closed.getDeletedEmail()).isEqualTo(email);

        // Kept through the grace period, gone after it: rows, files and the accounts in it.
        assertThat(deletionService.purgeOlderThan(Instant.now().minus(Duration.ofDays(1)))).isZero();
        assertThat(count("client", tenant)).isEqualTo(1);
        deletionService.purgeOlderThan(Instant.now().plusSeconds(60));
        assertThat(count("client", tenant)).isZero();
        assertThat(count("client_file", tenant)).isZero();
        assertThat(count("client_portal_link", tenant)).isZero();
        assertThat(userAccountRepository.existsById(tenant)).isFalse();
        assertThat(userAccountRepository.existsById(smm.getId())).isFalse();
        assertThat(fileStorage.load(storedKey).exists()).isFalse();
        // Everything left in the schema that carries owner_id is empty for this tenant.
        for (String table : jdbc.queryForList("SELECT table_name FROM information_schema.columns "
                + "WHERE table_schema = current_schema() AND column_name = 'owner_id'", String.class)) {
            assertThat(count(table, tenant)).as(table).isZero();
        }
    }

    @Test
    void aTeamMemberDeletesOnlyThemselves() {
        AuthResponse owner = register("owner-" + UUID.randomUUID() + "@example.com");
        UUID tenant = jwtService.parse(owner.accessToken()).userId();
        UserAccount smm = member(tenant, "Аня");
        HttpHeaders ownerH = bearer(owner.accessToken());
        HttpHeaders smmH = bearer(jwtService.issueAccessToken(smm));
        String clientId = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", clientBody(List.of(smm.getId())))
                .getBody().get("id");

        assertThat(send(smmH, HttpMethod.POST, "/api/v1/account/delete", Map.of("password", "password123"))
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(meStatus(smmH)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(meStatus(ownerH)).isEqualTo(HttpStatus.OK);
        List<?> team = restTemplate.exchange(url("/api/v1/team"), HttpMethod.GET, new HttpEntity<>(ownerH),
                List.class).getBody();
        assertThat(team).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM client_assignee WHERE user_id = ?", Integer.class,
                smm.getId())).isZero();

        deletionService.purgeOlderThan(Instant.now().plusSeconds(60));
        UserAccount purged = userAccountRepository.findById(smm.getId()).orElseThrow();
        assertThat(purged.getFullName()).isEqualTo("—");
        assertThat(purged.getDeletedEmail()).isNull();
        assertThat(purged.getEmail()).doesNotContain("member-");
        // The agency's work stays with the agency.
        assertThat(count("client", tenant)).isEqualTo(1);
        assertThat(send(ownerH, HttpMethod.GET, "/api/v1/clients/" + clientId, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    private AuthResponse register(String email) {
        return restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest(email, "password123", "Власниця", WorkMode.AGENCY), AuthResponse.class);
    }

    private UserAccount member(UUID tenant, String name) {
        EnumMap<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.FULL);
        }
        return userAccountRepository.save(new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), name, Role.SMM, WorkMode.AGENCY, tenant, UserStatus.ACTIVE, null,
                new MemberAccess(levels)));
    }

    private Map<String, Object> clientBody(List<UUID> staff) {
        return new HashMap<>(Map.of("name", "Готель", "niche", "Ніша", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380501234567", "contactEmail", "hotel@example.com", "stage", "INTRO",
                "assigneeIds", staff.stream().map(UUID::toString).toList()));
    }

    private int count(String table, UUID tenant) {
        return jdbc.queryForObject("SELECT count(*) FROM \"" + table + "\" WHERE owner_id = ?", Integer.class, tenant);
    }

    private HttpStatus meStatus(HttpHeaders h) {
        return HttpStatus.valueOf(restTemplate.exchange(url("/api/v1/auth/me"), HttpMethod.GET, new HttpEntity<>(h),
                String.class).getStatusCode().value());
    }

    private HttpStatus cabinetStatus(String token) {
        return HttpStatus.valueOf(restTemplate.getForEntity(url("/api/v1/portal/" + token + "?month=" + YearMonth.now()),
                String.class).getStatusCode().value());
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> upload(HttpHeaders auth, String clientId) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource("%PDF-1.4\n%бриф\n".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "brief.pdf";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(auth);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return restTemplate.exchange(url("/api/v1/clients/" + clientId + "/files"), HttpMethod.POST,
                new HttpEntity<>(form, headers), Map.class);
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
