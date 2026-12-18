package com.frilanceos.backend.notifications;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Telegram's Bot API over HTTPS. The token lives only in the server's
 * environment (TELEGRAM_BOT_TOKEN) and is never logged.
 */
@Component
public class HttpTelegramClient implements TelegramClient {

    private static final Logger log = LoggerFactory.getLogger(HttpTelegramClient.class);

    private final String token;
    private final String username;
    private final String webhookSecret;
    private final String publicUrl;
    private final RestClient http;

    public HttpTelegramClient(@Value("${app.telegram.bot-token:}") String token,
                              @Value("${app.telegram.bot-username:}") String username,
                              @Value("${app.telegram.webhook-secret:}") String webhookSecret,
                              @Value("${app.public-url:}") String publicUrl) {
        this.token = token == null ? "" : token.trim();
        this.username = username == null ? "" : username.trim().replaceFirst("^@", "");
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
        java.net.http.HttpClient jdk = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder()
                .baseUrl("https://api.telegram.org")
                .requestFactory(factory)
                .build();
    }

    @Override
    public boolean isConfigured() {
        return !token.isEmpty();
    }

    @Override
    public String botUsername() {
        return username;
    }

    @Override
    public void sendMessage(long chatId, String text) {
        if (!isConfigured()) {
            return;
        }
        call("sendMessage", Map.of("chat_id", chatId, "text", text, "disable_web_page_preview", true));
    }

    /**
     * Points Telegram at this server's webhook on every start, so a new domain
     * or a new secret needs no manual step. Without a public https address or
     * a secret the bot stays silent rather than accept unsigned updates.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void registerWebhook() {
        if (!isConfigured()) {
            return;
        }
        if (webhookSecret.isEmpty() || !publicUrl.startsWith("https://")) {
            log.warn("Telegram bot token is set, but TELEGRAM_WEBHOOK_SECRET or an https APP_PUBLIC_URL is missing;"
                    + " the bot will not receive messages");
            return;
        }
        try {
            call("setWebhook", Map.of(
                    "url", publicUrl + "/api/v1/telegram/webhook",
                    "secret_token", webhookSecret,
                    "allowed_updates", new String[] {"message"}));
            log.info("Telegram webhook registered");
            call("setMyCommands", Map.of("commands", List.of(
                    Map.of("command", "feedback", "description", "Залишити відгук про Freelance OS"),
                    Map.of("command", "stop", "description", "Вимкнути сповіщення"))));
        } catch (RuntimeException e) {
            log.warn("Could not register the Telegram webhook: {}", e.getClass().getSimpleName());
        }
    }

    private void call(String method, Map<String, ?> body) {
        http.post()
                .uri("/bot{token}/{method}", token, method)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }
}
