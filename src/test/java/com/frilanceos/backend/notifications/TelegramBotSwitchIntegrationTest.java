package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A new bot (Diana, Dec 29: «Робимо нового бота»): the saved chats belong to the old bot, so on the
 * first start with the new token they are cleared and everyone reconnects; a restart with the same
 * bot, or a rename, keeps them.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TelegramBotSwitchIntegrationTest {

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
        // What the server script writes when a new token is entered: the old bot's id.
        registry.add("app.telegram.previous-bot-id", () -> "111");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TelegramBotSwitch botSwitch;

    @MockBean
    private TelegramClient telegram;

    @Test
    void aNewBotClearsTheSavedChatsAndTheSameBotKeepsThem() {
        AuthResponse auth = restTemplate.postForObject("/api/v1/auth/register", new RegisterRequest(
                "bot-" + UUID.randomUUID() + "@example.com", "password123", "Власниця", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders team = new HttpHeaders();
        team.setBearerAuth(auth.accessToken());
        @SuppressWarnings("unchecked")
        Map<String, Object> client = restTemplate.exchange("/api/v1/clients", HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Кав'ярня", "status", "ACTIVE",
                        "contactName", "Олена", "contactPhone", "+380000000000", "contactEmail", "cafe@example.com"), team), Map.class).getBody();
        restTemplate.exchange("/api/v1/clients/" + client.get("id") + "/portal-people", HttpMethod.POST,
                new HttpEntity<>(Map.of("name", "Олена", "role", "OWNER", "canApprove", true, "seeAds", true,
                        "seePayments", true, "canRequest", true), team), Map.class);
        jdbc.update("DELETE FROM app_state");

        // The first start with this code, still the old bot: nothing to clear, its id is remembered.
        connectEveryone();
        when(telegram.botId()).thenReturn("111");
        botSwitch.checkBot();
        assertThat(connectedPeople()).isPositive();
        assertThat(connectedClients()).isPositive();
        assertThat(jdbc.queryForObject("SELECT state_value FROM app_state WHERE state_key = ?", String.class,
                TelegramBotSwitch.KEY)).isEqualTo("111");

        // The new bot: every chat is cleared, so «Підключити Telegram» shows again.
        when(telegram.botId()).thenReturn("222");
        botSwitch.checkBot();
        assertThat(connectedPeople()).isZero();
        assertThat(connectedClients()).isZero();

        // People reconnect to the new bot; restarts with it (or a rename) keep the chats.
        connectEveryone();
        botSwitch.checkBot();
        assertThat(connectedPeople()).isPositive();
        assertThat(connectedClients()).isPositive();
    }

    @Test
    void switchingTheBotAndTheCodeInOneUpdateStillClearsTheChats() {
        jdbc.update("DELETE FROM app_state");
        restTemplate.postForObject("/api/v1/auth/register", new RegisterRequest(
                "bot-" + UUID.randomUUID() + "@example.com", "password123", "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        connectEveryone();
        when(telegram.botId()).thenReturn("333");
        botSwitch.checkBot();
        assertThat(connectedPeople()).isZero();
    }

    private void connectEveryone() {
        jdbc.update("UPDATE user_account SET telegram_chat_id = 4242");
        jdbc.update("UPDATE client_portal_link SET tg_chat_id = 4343");
    }

    private int connectedPeople() {
        return jdbc.queryForObject("SELECT count(*) FROM user_account WHERE telegram_chat_id IS NOT NULL", Integer.class);
    }

    private int connectedClients() {
        return jdbc.queryForObject("SELECT count(*) FROM client_portal_link WHERE tg_chat_id IS NOT NULL", Integer.class);
    }
}
