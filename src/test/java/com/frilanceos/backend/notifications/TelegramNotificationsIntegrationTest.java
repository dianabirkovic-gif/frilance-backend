package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.LocalDate;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Telegram end to end: «Підключити Telegram» gives a t.me link, the bot's
 * /start with that code connects the chat, a client's answer in the cabinet
 * reaches the chat, and /stop or «Відключити» ends it. Telegram itself is mocked.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TelegramNotificationsIntegrationTest {

    private static final String SECRET = "test-webhook-secret";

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
        registry.add("app.feedback.notify-emails", () -> " Owner-" + RUN + "@Example.com ");
    }

    /** Keeps this class's site owner apart from accounts other test classes made in a shared database. */
    private static final String RUN = UUID.randomUUID().toString().substring(0, 8);

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @MockBean
    private TelegramClient telegram;

    @MockBean
    private OutgoingMail mail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        when(telegram.isConfigured()).thenReturn(true);
        when(telegram.botUsername()).thenReturn("FreelanceOSTestBot");
    }

    @Test
    @SuppressWarnings("unchecked")
    void connectsTheChatAndSendsTheClientsAnswer() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("tg-" + UUID.randomUUID() + "@example.com", "password123", "Фрілансерка",
                        WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        long chatId = 700_000_000L + (long) (Math.random() * 1_000_000);

        assertThat(exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody())
                .containsEntry("available", true).containsEntry("connected", false)
                .containsEntry("botUrl", "https://t.me/FreelanceOSTestBot");

        String link = (String) exchange(headers, HttpMethod.POST, "/api/v1/me/telegram/link", Map.of())
                .getBody().get("url");
        assertThat(link).startsWith("https://t.me/FreelanceOSTestBot?start=");
        String code = link.substring(link.indexOf("start=") + "start=".length());

        // A forged update without the secret is refused and connects nothing.
        assertThat(webhook(null, chatId, "/start " + code).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(webhook("wrong", chatId, "/start " + code).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody())
                .containsEntry("connected", false);

        // The real one connects, and the code works only once.
        assertThat(webhook(SECRET, chatId, "/start " + code).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(telegram).sendMessage(chatId, TelegramService.CONNECTED_TEXT);
        assertThat(exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody())
                .containsEntry("connected", true);
        webhook(SECRET, chatId + 1, "/start " + code);
        verify(telegram).sendMessage(chatId + 1, TelegramService.EXPIRED_TEXT);

        // The client asks for changes in the cabinet: the chat hears about it, with the comment.
        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Кав'ярня", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "cafe@example.com")).get("id");
        LocalDate date = LocalDate.of(2026, 12, 20);
        String postId = (String) post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "REELS", "title", "Новорічне меню",
                "scheduledDate", date.toString(), "status", "REVIEW")).get("id");
        String token = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-people", Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true)).get("token");
        clearInvocations(telegram);

        ResponseEntity<Map> decided = restTemplate.exchange(
                url("/api/v1/portal/" + token + "/posts/" + postId + "/decision"), HttpMethod.POST,
                new HttpEntity<>(Map.of("decision", "REQUEST_CHANGES", "comment", "Додайте ціну на какао")), Map.class);
        assertThat(decided.getStatusCode()).isEqualTo(HttpStatus.OK);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(telegram, timeout(5000)).sendMessage(eq(chatId), text.capture());
        assertThat(text.getValue())
                .contains("Клієнт «Кав'ярня» просить правки до поста «Новорічне меню» (20 грудня)")
                .contains("«Додайте ціну на какао»")
                .contains("https://app.example.test/content");

        // «Відключити» on the site stops the notices.
        exchange(headers, HttpMethod.DELETE, "/api/v1/me/telegram", null);
        restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/status"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "REVIEW"), headers), Map.class);
        clearInvocations(telegram);
        restTemplate.exchange(url("/api/v1/portal/" + token + "/posts/" + postId + "/decision"), HttpMethod.POST,
                new HttpEntity<>(Map.of("decision", "APPROVE")), Map.class);
        verify(telegram, after(500).never()).sendMessage(anyLong(), anyString());
    }

    @Test
    void stopInTheBotDisconnects() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("tg-stop-" + UUID.randomUUID() + "@example.com", "password123", "Власниця",
                        WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        long chatId = 800_000_000L + (long) (Math.random() * 1_000_000);
        String link = (String) exchange(headers, HttpMethod.POST, "/api/v1/me/telegram/link", Map.of())
                .getBody().get("url");
        webhook(SECRET, chatId, "/start " + link.substring(link.indexOf("start=") + 6));
        assertThat(exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody())
                .containsEntry("connected", true);

        webhook(SECRET, chatId, "/stop");
        verify(telegram).sendMessage(chatId, TelegramService.STOPPED_TEXT);
        assertThat(exchange(headers, HttpMethod.GET, "/api/v1/me/telegram", null).getBody())
                .containsEntry("connected", false);

        webhook(SECRET, chatId, "привіт");
        verify(telegram, timeout(1000).atLeastOnce()).sendMessage(chatId, TelegramService.HELLO_TEXT);
        verify(telegram, never()).sendMessage(eq(chatId + 1), anyString());
    }

    @Test
    void reviewsInTheBotEarnTheBonusOnceAndReachTheSiteOwner() {
        long ownerChat = 900_000_000L + (long) (Math.random() * 1_000_000);
        long userChat = ownerChat + 5_000_000L;
        connect(register("owner-" + RUN + "@example.com", "Власниця сайту"), ownerChat);
        HttpHeaders user = register("tg-review-" + UUID.randomUUID() + "@example.com", "Фрілансерка Оля");

        // Before connecting, the bot can't tell whose review it would be.
        webhook(SECRET, userChat, "/feedback");
        verify(telegram).sendMessage(userChat, TelegramService.FEEDBACK_NOT_CONNECTED_TEXT);
        connect(user, userChat);
        String trialEnd = (String) exchange(user, HttpMethod.GET, "/api/v1/billing/subscription", null)
                .getBody().get("accessUntil");

        webhook(SECRET, userChat, "/feedback@FreelanceOSTestBot");
        verify(telegram).sendMessage(userChat, TelegramService.FEEDBACK_ASK_TEXT);
        webhook(SECRET, userChat, "клас");
        verify(telegram).sendMessage(userChat, TelegramService.FEEDBACK_TOO_SHORT_TEXT);
        clearInvocations(telegram, mail);

        webhook(SECRET, userChat, "Дуже зручний контент-план, але бракує звітів для клієнта");
        verify(telegram).sendMessage(userChat, "Дякуємо за відгук! Ми додали 14 днів безкоштовного доступу до Vedy.");
        assertThat(exchange(user, HttpMethod.GET, "/api/v1/billing/subscription", null).getBody().get("accessUntil"))
                .isNotEqualTo(trialEnd);
        ArgumentCaptor<String> notice = ArgumentCaptor.forClass(String.class);
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat), notice.capture());
        assertThat(notice.getValue()).contains("Новий відгук у Telegram від Фрілансерка Оля")
                .contains("«Дуже зручний контент-план, але бракує звітів для клієнта»")
                .contains("нараховано бонус");
        verify(mail, timeout(5000)).send(eq("owner-" + RUN + "@example.com"), eq(FeedbackNotifier.SUBJECT),
                org.mockito.ArgumentMatchers.contains("бракує звітів"));

        // The window closed with that review: an ordinary message is not a second one.
        clearInvocations(telegram);
        webhook(SECRET, userChat, "а ще хочу темну тему для сайту");
        verify(telegram).sendMessage(userChat, TelegramService.HELLO_CONNECTED_TEXT);

        // A second review in one message still reaches the owner, without a second bonus.
        clearInvocations(telegram);
        webhook(SECRET, userChat, "/feedback Ще хочу темну тему й нагадування в календар");
        verify(telegram).sendMessage(userChat, TelegramService.FEEDBACK_THANKS_TEXT);
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat),
                org.mockito.ArgumentMatchers.contains("темну тему"));

        // A review on the site reaches the owner the same way.
        clearInvocations(telegram);
        ResponseEntity<Map> site = exchange(user, HttpMethod.POST, "/api/v1/billing/feedback",
                Map.of("text", "Відгук із сайту: все працює швидко"));
        assertThat(site.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(telegram, timeout(5000)).sendMessage(eq(ownerChat),
                org.mockito.ArgumentMatchers.contains("Новий відгук на сайті"));
    }

    private HttpHeaders register(String email, String name) {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest(email, "password123", name, WorkMode.FREELANCER), AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        return headers;
    }

    private void connect(HttpHeaders headers, long chatId) {
        String link = (String) exchange(headers, HttpMethod.POST, "/api/v1/me/telegram/link", Map.of())
                .getBody().get("url");
        webhook(SECRET, chatId, "/start " + link.substring(link.indexOf("start=") + 6));
    }

    private ResponseEntity<Void> webhook(String secret, long chatId, String text) {
        HttpHeaders headers = new HttpHeaders();
        if (secret != null) {
            headers.set("X-Telegram-Bot-Api-Secret-Token", secret);
        }
        Map<String, Object> update = Map.of("update_id", 1, "message", Map.of(
                "message_id", 1, "text", text, "chat", Map.of("id", chatId, "type", "private")));
        return restTemplate.exchange(url("/api/v1/telegram/webhook"), HttpMethod.POST,
                new HttpEntity<>(update, headers), Void.class);
    }

    private Map<String, Object> post(HttpHeaders headers, String path, Map<String, Object> body) {
        ResponseEntity<Map> response = exchange(headers, HttpMethod.POST, path, body);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> exchange(HttpHeaders headers, HttpMethod method, String path, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, headers), Map.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
