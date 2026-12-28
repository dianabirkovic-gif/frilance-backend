package com.frilanceos.backend.portal;

import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.notifications.TelegramClient;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Сповіщення в Telegram» in the client's cabinet: each person connects the agency's bot to their own
 * cabinet link and hears there that a post waits for them, a daily reminder while it still waits,
 * and that their request is done. The link in the path is the access, as for the rest of the cabinet.
 */
@Service
public class PortalTelegramService {

    /** The code in the bot link starts with this, so the bot tells a client's code from a team member's. */
    public static final String CODE_PREFIX = "c";
    private static final Duration LINK_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    public record PortalTelegramStatus(boolean available, boolean connected) {
    }

    public record PortalTelegramLink(String url) {
    }

    private final ClientPortalLinkRepository linkRepository;
    private final UserAccountRepository userAccountRepository;
    private final TelegramClient telegram;

    public PortalTelegramService(ClientPortalLinkRepository linkRepository, TelegramClient telegram,
                                 UserAccountRepository userAccountRepository) {
        this.linkRepository = linkRepository;
        this.userAccountRepository = userAccountRepository;
        this.telegram = telegram;
    }

    @Transactional(readOnly = true)
    public PortalTelegramStatus status(String token) {
        return statusOf(findLinkOrThrow(token));
    }

    @Transactional
    public PortalTelegramLink start(String token) {
        ClientPortalLink link = findLinkOrThrow(token);
        if (!available()) {
            throw ApiException.conflict("Telegram is not set up on this server").withCode("TELEGRAM_NOT_CONFIGURED");
        }
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String code = CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        link.startTelegramLink(code, Instant.now().plus(LINK_TTL));
        return new PortalTelegramLink("https://t.me/" + telegram.botUsername() + "?start=" + code);
    }

    @Transactional
    public PortalTelegramStatus disconnect(String token) {
        ClientPortalLink link = findLinkOrThrow(token);
        link.disconnectTelegram();
        return statusOf(link);
    }

    private PortalTelegramStatus statusOf(ClientPortalLink link) {
        return new PortalTelegramStatus(available(), link.getTelegramChatId() != null);
    }

    private boolean available() {
        return telegram.isConfigured() && !telegram.botUsername().isEmpty();
    }

    private ClientPortalLink findLinkOrThrow(String token) {
        if (token == null || token.length() < 20 || token.length() > 64) {
            throw ApiException.notFound("Link not found");
        }
        return linkRepository.findByToken(token)
                .filter(link -> !userAccountRepository.existsByIdAndStatus(link.getOwnerId(), UserStatus.DELETED))
                .orElseThrow(() -> ApiException.notFound("Link not found"));
    }
}
