package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The 9:00 messages (the owner's payments, everyone's plan of the day) and the reminder an hour
 * before an event, end to end with a mocked Telegram. The schedules are off; the test runs the jobs.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class MorningTelegramIntegrationTest {

    private static final String SECRET = "test-webhook-secret";
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.public-url", () -> "https://app.example.test");
        registry.add("app.telegram.webhook-secret", () -> SECRET);
        registry.add("app.telegram.morning-cron", () -> "-");
        registry.add("app.telegram.event-reminder-cron", () -> "-");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private MorningTelegramJob morningJob;

    @Autowired
    private EventReminderJob reminderJob;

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
    void sendsPaymentsAndThePlanAtNineAndRespectsTheSwitches() {
        LocalDate today = LocalDate.now(KYIV);
        HttpHeaders headers = signUp();
        long chatId = connect(headers);

        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Кав'ярня", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "cafe@example.com")).get("id");
        post(headers, "/api/v1/content-plan/posts", Map.of("clientId", clientId, "type", "REELS",
                "title", "Новорічне меню", "scheduledDate", today.toString(), "status", "DRAFT"));
        post(headers, "/api/v1/content-plan/posts", Map.of("clientId", clientId, "type", "POST",
                "title", "Какао з маршмелоу", "scheduledDate", today.plusDays(1).toString(), "status", "REVIEW"));
        post(headers, "/api/v1/events", Map.of("title", "Фотосесія", "kind", "SHOOT",
                "date", today.toString(), "time", "23:59", "clientId", clientId));
        invoice(headers, clientId, "Ведення Instagram", today);
        invoice(headers, clientId, "Таргет, листопад", today.minusDays(1));

        clearInvocations(telegram);
        assertThat(morningJob.sendFor(today)).isEqualTo(2);
        ArgumentCaptor<String> texts = ArgumentCaptor.forClass(String.class);
        verify(telegram, times(2)).sendMessage(eq(chatId), texts.capture());
        String payments = texts.getAllValues().get(0);
        String plan = texts.getAllValues().get(1);
        assertThat(payments).startsWith("💰 Оплати клієнтів на сьогодні")
                .contains("Сьогодні термін оплати:\n• Кав'ярня: Ведення Instagram, 12")
                .contains("Ще не оплачено:\n• Кав'ярня: Таргет, листопад, 12")
                .contains("https://app.example.test/finance");
        assertThat(plan).startsWith("☀️ План на сьогодні")
                .contains("Події:\n• 23:59 «Фотосесія» · Кав'ярня")
                .contains("Публікації:\n• Кав'ярня: «Новорічне меню»")
                .contains("Чекають погодження клієнта:\n• Кав'ярня: «Какао з маршмелоу» (публікація завтра)")
                .doesNotContain("Ведення Instagram");

        // Switched off in Налаштування: nothing at 9:00.
        Map<String, Object> status = exchange(headers, HttpMethod.PUT, "/api/v1/me/telegram/notices",
                Map.of("morningPlan", false, "eventReminders", true, "payments", false)).getBody();
        assertThat(status).containsEntry("morningPlan", false).containsEntry("payments", false)
                .containsEntry("eventReminders", true);
        clearInvocations(telegram);
        assertThat(morningJob.sendFor(today)).isZero();
        verify(telegram, never()).sendMessage(eq(chatId), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void remindsAnHourBeforeAnEventOnce() {
        HttpHeaders headers = signUp();
        long chatId = connect(headers);
        ZonedDateTime start = ZonedDateTime.now(KYIV).plusMinutes(40).truncatedTo(ChronoUnit.MINUTES);
        ZonedDateTime later = start.plusHours(3);
        post(headers, "/api/v1/events", Map.of("title", "Дзвінок з готелем", "kind", "ZOOM",
                "date", start.toLocalDate().toString(), "time", start.toLocalTime().toString()));
        post(headers, "/api/v1/events", Map.of("title", "Пізніше", "kind", "MEETING",
                "date", later.toLocalDate().toString(), "time", later.toLocalTime().toString()));

        clearInvocations(telegram);
        Instant now = Instant.now();
        reminderJob.sendDue(now);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(telegram).sendMessage(eq(chatId), text.capture());
        assertThat(text.getValue()).startsWith("⏰ Через ").contains("Zoom «Дзвінок з готелем»")
                .contains(start.format(DateTimeFormatter.ofPattern("HH:mm")))
                .doesNotContain("Пізніше");

        // Once only.
        clearInvocations(telegram);
        reminderJob.sendDue(now.plusSeconds(300));
        verify(telegram, never()).sendMessage(anyLong(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allNoticesStartOn() {
        HttpHeaders headers = signUp();
        Map<String, Object> status = exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody();
        assertThat(status).containsEntry("morningPlan", true).containsEntry("eventReminders", true)
                .containsEntry("payments", true);
    }

    // ---- helpers ----

    private HttpHeaders signUp() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("morning-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест",
                        WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        return headers;
    }

    @SuppressWarnings("unchecked")
    private long connect(HttpHeaders headers) {
        long chatId = 800_000_000L + (long) (Math.random() * 1_000_000);
        String link = (String) exchange(headers, HttpMethod.POST, "/api/v1/me/telegram/link", Map.of())
                .getBody().get("url");
        String code = link.substring(link.indexOf("start=") + "start=".length());
        HttpHeaders hook = new HttpHeaders();
        hook.set("X-Telegram-Bot-Api-Secret-Token", SECRET);
        restTemplate.exchange(url("/api/v1/telegram/webhook"), HttpMethod.POST, new HttpEntity<>(Map.of(
                "update_id", 1, "message", Map.of("text", "/start " + code,
                        "chat", Map.of("id", chatId, "type", "private"))), hook), Void.class);
        return chatId;
    }

    private void invoice(HttpHeaders headers, String clientId, String title, LocalDate due) {
        Map<String, Object> body = new HashMap<>();
        body.put("type", "INCOME");
        body.put("amount", 12500);
        body.put("entryDate", due.minusDays(10).toString());
        body.put("title", title);
        body.put("clientId", clientId);
        body.put("paymentStatus", "PENDING");
        body.put("paymentMethod", "INVOICE");
        body.put("dueDate", due.toString());
        post(headers, "/api/v1/finance/entries", body);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(HttpHeaders headers, String path, Map<String, Object> body) {
        ResponseEntity<Map> response = exchange(headers, HttpMethod.POST, path, body);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response.getBody();
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> exchange(HttpHeaders headers, HttpMethod method, String path, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, headers), Map.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
