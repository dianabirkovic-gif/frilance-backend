package com.frilanceos.backend.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.notifications.TelegramService.TelegramLink;
import com.frilanceos.backend.notifications.TelegramService.TelegramNotices;
import com.frilanceos.backend.notifications.TelegramService.TelegramStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** «Підключити Telegram» for the signed-in person, and the bot's webhook. */
@RestController
public class TelegramController {

    private final TelegramService telegramService;
    private final byte[] webhookSecret;

    public TelegramController(TelegramService telegramService,
                              @Value("${app.telegram.webhook-secret:}") String webhookSecret) {
        this.telegramService = telegramService;
        this.webhookSecret = (webhookSecret == null ? "" : webhookSecret.trim()).getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/api/v1/me/telegram")
    public ResponseEntity<TelegramStatus> status(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(telegramService.status(currentUser));
    }

    @PostMapping("/api/v1/me/telegram/link")
    public ResponseEntity<TelegramLink> link(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(telegramService.startLink(currentUser));
    }

    @PutMapping("/api/v1/me/telegram/notices")
    public ResponseEntity<TelegramStatus> notices(@AuthenticationPrincipal SecurityUser currentUser,
                                                  @RequestBody TelegramNotices request) {
        return ResponseEntity.ok(telegramService.updateNotices(currentUser, request));
    }

    @DeleteMapping("/api/v1/me/telegram")
    public ResponseEntity<TelegramStatus> disconnect(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(telegramService.disconnect(currentUser));
    }

    /**
     * Telegram posts every bot update here with the secret we gave it in
     * setWebhook. Anything without that exact secret is refused, so nobody
     * can forge a "/start CODE".
     */
    @PostMapping("/api/v1/telegram/webhook")
    public ResponseEntity<Void> webhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
            @RequestBody JsonNode update) {
        if (webhookSecret.length == 0 || secret == null
                || !MessageDigest.isEqual(webhookSecret, secret.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(403).build();
        }
        telegramService.handleUpdate(update);
        return ResponseEntity.ok().build();
    }
}
