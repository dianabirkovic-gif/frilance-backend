package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.frilanceos.backend.portal.ClientPortalLink;
import com.frilanceos.backend.portal.ClientPortalLinkRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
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
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Each person hears in Telegram only about the clients they are on (Diana, Dec 23): the SMM staffed
 * on a client gets its reminders and plan, a colleague on another client and a project manager who
 * may open every client get none of it, an event without a client reminds only whoever added it,
 * and the owner hears about every client until she switches «Усі клієнти» off.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TelegramAudienceIntegrationTest {

    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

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

    @Autowired
    private MorningTelegramJob morningJob;

    @Autowired
    private EventReminderJob reminderJob;

    @Autowired
    private ClientPortalLinkRepository portalLinkRepository;

    @MockBean
    private TelegramClient telegram;

    @MockBean
    private OutgoingMail mail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        when(telegram.isConfigured()).thenReturn(true);
        when(telegram.botUsername()).thenReturn("VedyTestBot");
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyoneHearsOnlyAboutTheirOwnClients() {
        AuthResponse ownerAuth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "aud-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест", WorkMode.AGENCY),
                AuthResponse.class);
        UUID tenant = jwtService.parse(ownerAuth.accessToken()).userId();
        HttpHeaders ownerH = bearer(ownerAuth.accessToken());
        UserAccount lera = member(tenant, Role.SMM, "Лєра");
        UserAccount ira = member(tenant, Role.SMM, "Іра");
        UserAccount alina = member(tenant, Role.PROJECT_MANAGER, "Аліна");
        long ownerChat = connect(userAccountRepository.findById(tenant).orElseThrow());
        long leraChat = connect(lera);
        long iraChat = connect(ira);
        long alinaChat = connect(alina);

        String hotel = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", client("Готель", List.of(lera.getId())))
                .getBody().get("id");
        send(ownerH, HttpMethod.POST, "/api/v1/clients", client("Кав'ярня", List.of(ira.getId())));

        ZonedDateTime start = ZonedDateTime.now(KYIV).plusMinutes(40).truncatedTo(ChronoUnit.MINUTES);
        send(ownerH, HttpMethod.POST, "/api/v1/events", Map.of("title", "Зйомка в готелі", "kind", "SHOOT",
                "date", start.toLocalDate().toString(), "time", start.toLocalTime().toString(), "clientId", hotel));
        send(ownerH, HttpMethod.POST, "/api/v1/events", Map.of("title", "Мій дзвінок", "kind", "ZOOM",
                "date", start.toLocalDate().toString(), "time", start.toLocalTime().toString()));

        // Reminders: the hotel's shoot goes to Лєра and the owner, the owner's own call to her alone.
        clearInvocations(telegram);
        reminderJob.sendDue(Instant.now());
        verify(telegram).sendMessage(eq(leraChat), contains("Зйомка в готелі"));
        verify(telegram, never()).sendMessage(eq(leraChat), contains("Мій дзвінок"));
        verify(telegram).sendMessage(eq(ownerChat), contains("Зйомка в готелі"));
        verify(telegram).sendMessage(eq(ownerChat), contains("Мій дзвінок"));
        verify(telegram, never()).sendMessage(eq(iraChat), anyString());
        verify(telegram, never()).sendMessage(eq(alinaChat), anyString());

        // The 9:00 plan: the hotel's post is in Лєра's plan, not in Іра's or Аліна's.
        LocalDate today = LocalDate.now(KYIV);
        send(ownerH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of("clientId", hotel, "type", "REELS",
                "title", "Новорічний ролик", "scheduledDate", today.toString(), "status", "DRAFT"));
        clearInvocations(telegram);
        morningJob.sendFor(today);
        verify(telegram).sendMessage(eq(leraChat), contains("Новорічний ролик"));
        verify(telegram, never()).sendMessage(eq(iraChat), contains("Новорічний ролик"));
        verify(telegram, never()).sendMessage(eq(alinaChat), contains("Новорічний ролик"));
        verify(telegram).sendMessage(eq(ownerChat), contains("Новорічний ролик"));

        // «Перевірка в агенції»: Аліна checks Reels by default, but she is not on the hotel.
        HttpHeaders leraH = bearer(jwtService.issueAccessToken(lera));
        String postId = (String) send(leraH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of(
                "clientId", hotel, "type", "REELS", "title", "Ролик на перевірку", "scheduledDate", today.toString(),
                "status", "DRAFT")).getBody().get("id");
        clearInvocations(telegram);
        send(leraH, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + postId + "/status", Map.of("status", "CHECK"));
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat), contains("Ролик на перевірку"));
        verify(telegram, never()).sendMessage(eq(alinaChat), anyString());

        // The owner switches «Усі клієнти» off: she is not on the hotel's team, so she hears no more of it.
        Map<String, Object> status = send(ownerH, HttpMethod.PUT, "/api/v1/me/telegram/notices",
                Map.of("morningPlan", true, "eventReminders", true, "allClients", false)).getBody();
        assertThat(status).containsEntry("allClients", false).containsEntry("payments", true);
        ZonedDateTime later = ZonedDateTime.now(KYIV).plusMinutes(45).truncatedTo(ChronoUnit.MINUTES);
        send(leraH, HttpMethod.POST, "/api/v1/events", Map.of("title", "Друга зйомка", "kind", "SHOOT",
                "date", later.toLocalDate().toString(), "time", later.toLocalTime().toString(), "clientId", hotel));
        clearInvocations(telegram);
        reminderJob.sendDue(Instant.now());
        verify(telegram).sendMessage(eq(leraChat), contains("Друга зйомка"));
        verify(telegram, never()).sendMessage(eq(ownerChat), anyString());

        // A team member has no such switch.
        Map<String, Object> leraStatus = send(leraH, HttpMethod.GET, "/api/v1/me/telegram", null).getBody();
        assertThat(leraStatus).containsEntry("allClients", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void theOwnerHearsWhatHerTeamDoesWithPosts() {
        AuthResponse ownerAuth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "team-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест", WorkMode.AGENCY),
                AuthResponse.class);
        UUID tenant = jwtService.parse(ownerAuth.accessToken()).userId();
        HttpHeaders ownerH = bearer(ownerAuth.accessToken());
        UserAccount lera = member(tenant, Role.SMM, "Лєра");
        long ownerChat = connect(userAccountRepository.findById(tenant).orElseThrow());
        connect(lera);
        HttpHeaders leraH = bearer(jwtService.issueAccessToken(lera));
        String hotel = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", client("Готель", List.of(lera.getId())))
                .getBody().get("id");
        String today = LocalDate.now(KYIV).toString();

        // A new post by Лєра, then marked published.
        clearInvocations(telegram);
        String postId = (String) send(leraH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of(
                "clientId", hotel, "type", "POST", "title", "Меню на свята", "scheduledDate", today,
                "status", "DRAFT")).getBody().get("id");
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat), contains("Лєра додав(-ла) пост «Меню на свята» для «Готель»"));
        send(leraH, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + postId + "/status", Map.of("status", "PUBLISHED"));
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat), contains("Лєра опублікував(-ла) пост «Меню на свята»"));

        // Her own posts need no notice.
        clearInvocations(telegram);
        send(ownerH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of("clientId", hotel, "type", "POST",
                "title", "Мій пост", "scheduledDate", today, "status", "DRAFT"));

        // «Дії команди» off: Лєра's next post stays quiet.
        Map<String, Object> status = send(ownerH, HttpMethod.PUT, "/api/v1/me/telegram/notices",
                Map.of("morningPlan", true, "eventReminders", true, "teamActivity", false)).getBody();
        assertThat(status).containsEntry("teamActivity", false).containsEntry("allClients", true);
        send(leraH, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of("clientId", hotel, "type", "POST",
                "title", "Тихий пост", "scheduledDate", today, "status", "DRAFT"));
        verify(telegram, after(1500).never()).sendMessage(eq(ownerChat), anyString());

        Map<String, Object> leraStatus = send(leraH, HttpMethod.GET, "/api/v1/me/telegram", null).getBody();
        assertThat(leraStatus).containsEntry("teamActivity", null);
    }

    /** Diana, Dec 29: a Zoom with a client shows in their cabinet with its link, and reminds them too. */
    @Test
    void aMeetingShownToTheClientIsInTheirCabinetAndRemindsThem() {
        meetingFlow(WorkMode.AGENCY);
    }

    /** Diana, Dec 29: the same for a freelancer's workspace. */
    @Test
    void aFreelancersMeetingWorksTheSame() {
        meetingFlow(WorkMode.FREELANCER);
    }

    @SuppressWarnings("unchecked")
    private void meetingFlow(WorkMode mode) {
        AuthResponse ownerAuth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "meet-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест", mode),
                AuthResponse.class);
        HttpHeaders ownerH = bearer(ownerAuth.accessToken());
        long ownerChat = connect(userAccountRepository.findById(jwtService.parse(ownerAuth.accessToken()).userId())
                .orElseThrow());
        String clientId = (String) send(ownerH, HttpMethod.POST, "/api/v1/clients", client("Готель", List.of()))
                .getBody().get("id");
        Map<String, Object> person = send(ownerH, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true))
                .getBody();
        String token = (String) person.get("token");
        ClientPortalLink link = portalLinkRepository.findByToken(token).orElseThrow();
        long clientChat = 800_000_000L + (long) (Math.random() * 1_000_000);
        link.connectTelegram(clientChat);
        portalLinkRepository.save(link);

        ZonedDateTime start = ZonedDateTime.now(KYIV).plusMinutes(40).truncatedTo(ChronoUnit.MINUTES);
        String date = start.toLocalDate().toString();
        String time = start.toLocalTime().toString();
        // A Zoom is shown to the client by default; a shoot is not.
        send(ownerH, HttpMethod.POST, "/api/v1/events", Map.of("title", "Стратегія на січень", "kind", "ZOOM",
                "date", date, "time", time, "clientId", clientId, "meetingUrl", "https://zoom.us/j/123"));
        send(ownerH, HttpMethod.POST, "/api/v1/events", Map.of("title", "Зйомка номерів", "kind", "SHOOT",
                "date", date, "time", time, "clientId", clientId));
        // Only an http(s) link may reach a client.
        ResponseEntity<Map> bad = restTemplate.exchange(url("/api/v1/events"), HttpMethod.POST,
                new HttpEntity<>(Map.of("title", "Погане посилання", "kind", "ZOOM", "date", date, "time", time,
                        "clientId", clientId, "meetingUrl", "javascript:alert(1)"), ownerH), Map.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);

        Map<String, Object> cabinet = restTemplate.getForObject(
                url("/api/v1/portal/" + token + "?month=" + start.toLocalDate().toString().substring(0, 7)), Map.class);
        List<Map<String, Object>> meetings = (List<Map<String, Object>>) cabinet.get("meetings");
        assertThat(meetings).hasSize(1);
        assertThat(meetings.get(0)).containsEntry("title", "Стратегія на січень").containsEntry("kind", "ZOOM")
                .containsEntry("meetingUrl", "https://zoom.us/j/123");

        // The team's feed says which events the client sees.
        List<Map<String, Object>> ledger = restTemplate.exchange(
                url("/api/v1/dashboard/events?month=" + start.toLocalDate().toString().substring(0, 7)),
                HttpMethod.GET, new HttpEntity<>(null, ownerH), List.class).getBody();
        assertThat(ledger).anySatisfy(entry -> assertThat(entry).containsEntry("description", "Стратегія на січень")
                .containsEntry("showToClient", true).containsEntry("meetingUrl", "https://zoom.us/j/123"));

        // «На сьогодні» gives the team the same link to join (when the call is today, as it is here
        // unless the test runs in the last 40 minutes before midnight).
        if (start.toLocalDate().equals(LocalDate.now(KYIV))) {
            Map<String, Object> overview = send(ownerH, HttpMethod.GET, "/api/v1/dashboard/overview", null).getBody();
            List<Map<String, Object>> today = (List<Map<String, Object>>) overview.get("today");
            assertThat(today).anySatisfy(item -> assertThat(item).containsEntry("title", "Стратегія на січень")
                    .containsEntry("meetingUrl", "https://zoom.us/j/123"));
        }

        clearInvocations(telegram);
        reminderJob.sendDue(Instant.now());
        verify(telegram).sendMessage(eq(clientChat), contains("Приєднатися: https://zoom.us/j/123"));
        // The team's reminder carries the link too.
        verify(telegram).sendMessage(eq(ownerChat), contains("Приєднатися: https://zoom.us/j/123"));
        verify(telegram, never()).sendMessage(eq(clientChat), contains("Зйомка номерів"));
    }

    // ---- helpers ----

    private UserAccount member(UUID tenant, Role role, String name) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.FULL);
        }
        return userAccountRepository.save(new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), name, role, WorkMode.AGENCY, tenant, UserStatus.ACTIVE, null,
                new MemberAccess(levels)));
    }

    private long connect(UserAccount account) {
        long chatId = 700_000_000L + (long) (Math.random() * 1_000_000);
        account.connectTelegram(chatId);
        userAccountRepository.save(account);
        return chatId;
    }

    private Map<String, Object> client(String name, List<UUID> staff) {
        return new HashMap<>(Map.of("name", name, "niche", "Ніша", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380501234567", "contactEmail", "client@example.com", "stage", "INTRO",
                "assigneeIds", staff.stream().map(UUID::toString).toList()));
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> send(HttpHeaders h, HttpMethod method, String path, Object body) {
        ResponseEntity<Map> response = restTemplate.exchange(url(path), method, new HttpEntity<>(body, h), Map.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response;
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
