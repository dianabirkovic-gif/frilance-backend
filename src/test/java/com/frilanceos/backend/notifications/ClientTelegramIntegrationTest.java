package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The client's Telegram (Diana, Dec 24): each person in the cabinet connects the bot from their own
 * link and hears that a post waits for their approval, a daily reminder while it still waits, and that
 * their own request is done. Someone who may not approve hears nothing about posts; a new link or
 * /stop cuts the chat off.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ClientTelegramIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.telegram.morning-cron", () -> "-");
        registry.add("app.telegram.event-reminder-cron", () -> "-");
        registry.add("app.telegram.client-reminder-cron", () -> "-");
        registry.add("app.public-url", () -> "https://vedy.test");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TelegramService telegramService;

    @Autowired
    private ClientTelegramNotifier notifier;

    @Autowired
    private ObjectMapper json;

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
    void theCabinetPeopleHearAboutTheirApprovalsAndRequests() throws Exception {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "ctg-" + UUID.randomUUID() + "@example.com", "password123", "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders team = new HttpHeaders();
        team.setBearerAuth(auth.accessToken());
        String clientId = (String) send(team, HttpMethod.POST, "/api/v1/clients", Map.of("name", "Готель",
                "status", "ACTIVE", "contactName", "Олена", "contactPhone", "+380000000000",
                "contactEmail", "hotel@example.com")).getBody().get("id");
        Map<String, Object> owner = send(team, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Олена", "role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true,
                        "canRequest", true)).getBody();
        Map<String, Object> manager = send(team, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Ігор", "role", "MANAGER", "canApprove", false, "seeAds", false, "seePayments", false,
                        "canRequest", true)).getBody();
        String ownerToken = (String) owner.get("token");
        String managerToken = (String) manager.get("token");
        HttpHeaders nobody = new HttpHeaders();

        // Connecting: the cabinet hands out a bot link, /start with its code ties this chat to this person.
        assertThat(send(nobody, HttpMethod.GET, "/api/v1/portal/" + ownerToken + "/telegram", null).getBody())
                .containsEntry("available", true).containsEntry("connected", false);
        long olenaChat = 810_000_001L + (long) (Math.random() * 1000);
        long ihorChat = olenaChat + 5000;
        connect(ownerToken, olenaChat);
        connect(managerToken, ihorChat);
        verify(telegram).sendMessage(eq(olenaChat), contains("Готово! Сюди приходитимуть сповіщення з вашого кабінету"));
        assertThat(send(nobody, HttpMethod.GET, "/api/v1/portal/" + ownerToken + "/telegram", null).getBody())
                .containsEntry("connected", true);

        // A post goes to the client: Олена may approve it, Ігор may not.
        clearInvocations(telegram);
        String today = LocalDate.now().toString();
        send(team, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of("clientId", clientId, "type", "REELS",
                "title", "Новорічне меню", "scheduledDate", today, "status", "REVIEW"));
        verify(telegram, timeout(5000)).sendMessage(eq(olenaChat),
                contains("Новий контент на погодження: Reels «Новорічне меню»"));
        verify(telegram, timeout(5000)).sendMessage(eq(olenaChat), contains("https://vedy.test/portal/" + ownerToken));
        verify(telegram, after(800).never()).sendMessage(eq(ihorChat), anyString());

        // The daily reminder: nothing the same day, then the post that still waits.
        clearInvocations(telegram);
        notifier.sendReminders(Instant.now());
        verify(telegram, after(800).never()).sendMessage(eq(olenaChat), anyString());
        notifier.sendReminders(Instant.now().plus(Duration.ofDays(1)));
        verify(telegram, timeout(5000)).sendMessage(eq(olenaChat), contains("Чекає на ваше погодження: 1 публікація"));
        verify(telegram, after(500).never()).sendMessage(eq(ihorChat), anyString());

        // Ігор's request is done: he hears it, Олена does not.
        String requestId = (String) send(nobody, HttpMethod.POST, "/api/v1/portal/" + managerToken + "/requests",
                Map.of("title", "Змінити фото в шапці", "urgent", false)).getBody().get("id");
        clearInvocations(telegram);
        send(team, HttpMethod.PATCH, "/api/v1/client-requests/" + requestId, Map.of("status", "DONE"));
        verify(telegram, timeout(5000)).sendMessage(eq(ihorChat), contains("Ваш запит виконано: «Змінити фото в шапці»"));
        verify(telegram, after(800).never()).sendMessage(eq(olenaChat), anyString());

        // Diana, Dec 27: the team answers in words, and can say a request can't be done (with a reason).
        String second = (String) send(nobody, HttpMethod.POST, "/api/v1/portal/" + managerToken + "/requests",
                Map.of("title", "Зняти відео в офісі", "urgent", false)).getBody().get("id");
        clearInvocations(telegram);
        send(team, HttpMethod.PATCH, "/api/v1/client-requests/" + second,
                Map.of("status", "IN_PROGRESS", "reply", "Знімемо в четвер"));
        verify(telegram, timeout(5000)).sendMessage(eq(ihorChat),
                contains("Агенція відповіла на ваш запит «Зняти відео в офісі»:\n\nЗнімемо в четвер"));
        clearInvocations(telegram);
        Map<String, Object> declined = send(team, HttpMethod.PATCH, "/api/v1/client-requests/" + second,
                Map.of("status", "DECLINED", "reply", "Офіс закритий до 10 січня")).getBody();
        assertThat(declined).containsEntry("status", "DECLINED").containsEntry("reply", "Офіс закритий до 10 січня");
        verify(telegram, timeout(5000)).sendMessage(eq(ihorChat), contains("Агенція не може виконати ваш запит"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cabinet = (List<Map<String, Object>>) send(nobody, HttpMethod.GET,
                "/api/v1/portal/" + managerToken, null).getBody().get("requests");
        assertThat(cabinet).anySatisfy(item -> assertThat(item).containsEntry("reply", "Офіс закритий до 10 січня"));

        // /stop from Ігор's chat, and a new link for Олена: both stop hearing.
        telegramService.handleUpdate(json.readTree("{\"message\":{\"chat\":{\"id\":" + ihorChat
                + ",\"type\":\"private\"},\"text\":\"/stop\"}}"));
        assertThat(send(nobody, HttpMethod.GET, "/api/v1/portal/" + managerToken + "/telegram", null).getBody())
                .containsEntry("connected", false);
        String newToken = (String) send(team, HttpMethod.POST, "/api/v1/clients/" + clientId + "/portal-people/"
                + owner.get("id") + "/renew", Map.of()).getBody().get("token");
        assertThat(send(nobody, HttpMethod.GET, "/api/v1/portal/" + newToken + "/telegram", null).getBody())
                .containsEntry("connected", false);
    }

    private void connect(String token, long chatId) throws Exception {
        String link = (String) send(new HttpHeaders(), HttpMethod.POST, "/api/v1/portal/" + token + "/telegram/link",
                Map.of()).getBody().get("url");
        assertThat(link).startsWith("https://t.me/VedyTestBot?start=c");
        String code = link.substring(link.indexOf("start=") + 6);
        telegramService.handleUpdate(json.readTree("{\"message\":{\"chat\":{\"id\":" + chatId
                + ",\"type\":\"private\"},\"text\":\"/start " + code + "\"}}"));
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> send(HttpHeaders h, HttpMethod method, String path, Object body) {
        ResponseEntity<Map> response = restTemplate.exchange(url(path), method, new HttpEntity<>(body, h), Map.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
