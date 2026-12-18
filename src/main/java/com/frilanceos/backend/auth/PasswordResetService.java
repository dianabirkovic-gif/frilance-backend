package com.frilanceos.backend.auth;

import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Self-service password reset by a mailed one-time link.
 *
 * <ul>
 *   <li>{@link #requestReset} answers the same for every e-mail — unknown,
 *       still-invited or real — and the mail is sent on another thread, so
 *       neither the reply nor its timing says whether an account exists.</li>
 *   <li>The secret is 32 random bytes; only its SHA-256 is stored (a fast hash
 *       is enough for a high-entropy, short-lived secret, and it lets the token
 *       be looked up directly).</li>
 *   <li>A link works once, for {@link #TOKEN_TTL}; using one burns every other
 *       outstanding link for the account. At most {@link #MAX_REQUESTS_PER_HOUR}
 *       links are issued per account per hour, beyond that requests are quietly
 *       ignored (still the same answer).</li>
 *   <li>Only ACTIVE accounts can reset: an INVITED account has to be claimed
 *       with its invite token, not taken over through its e-mail.</li>
 * </ul>
 *
 * <p>Known limit: access tokens already issued stay valid until they expire
 * (there is no revocation yet — see CLAUDE.md, "No refresh-token rotation").
 */
@Service
public class PasswordResetService {

    static final Duration TOKEN_TTL = Duration.ofHours(1);
    static final int MAX_REQUESTS_PER_HOUR = 3;

    private final UserAccountRepository userAccountRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle loginThrottle;
    private final OutgoingMail outgoingMail;
    private final TaskExecutor taskExecutor;
    private final TransactionTemplate transactionTemplate;
    private final String publicUrl;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(UserAccountRepository userAccountRepository,
                                PasswordResetTokenRepository tokenRepository,
                                PasswordEncoder passwordEncoder,
                                LoginThrottle loginThrottle,
                                OutgoingMail outgoingMail,
                                TaskExecutor taskExecutor,
                                PlatformTransactionManager transactionManager,
                                @Value("${app.public-url:}") String publicUrl) {
        this.userAccountRepository = userAccountRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.loginThrottle = loginThrottle;
        this.outgoingMail = outgoingMail;
        this.taskExecutor = taskExecutor;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
    }

    /** Always returns normally; see the class Javadoc for why. */
    public void requestReset(String email) {
        PendingMail mail = transactionTemplate.execute(status -> issueToken(email));
        if (mail != null) {
            taskExecutor.execute(() -> outgoingMail.send(mail.to(), mail.subject(), mail.body()));
        }
    }

    private PendingMail issueToken(String email) {
        UserAccount user = userAccountRepository.findByEmail(email)
                .or(() -> userAccountRepository.findFirstByEmailIgnoreCase(email.trim()))
                .orElse(null);
        if (user == null || user.getStatus() != UserStatus.ACTIVE) {
            return null;
        }
        Instant now = Instant.now();
        if (tokenRepository.countByUserIdAndCreatedAtAfter(user.getId(), now.minus(Duration.ofHours(1)))
                >= MAX_REQUESTS_PER_HOUR) {
            return null;
        }
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        tokenRepository.save(new PasswordResetToken(user.getId(), sha256(token), now.plus(TOKEN_TTL)));

        String link = publicUrl + "/reset-password?token=" + token;
        String body = """
                Вітаємо, %s!

                Ви або хтось інший попросили змінити пароль у Freelance OS.
                Щоб задати новий пароль, відкрийте це посилання протягом години:

                %s

                Якщо ви нічого не просили, просто проігноруйте цей лист, і пароль лишиться тим самим.

                Freelance OS
                """.formatted(user.getFullName(), link);
        return new PendingMail(user.getEmail(), "Зміна пароля у Freelance OS", body);
    }

    /** Sets the new password; any failure is the same generic 400. */
    public void confirmReset(String token, String newPassword) {
        String email = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            PasswordResetToken resetToken = tokenRepository.findByTokenHash(sha256(token))
                    .filter(t -> t.isUsable(now))
                    .orElseThrow(PasswordResetService::invalidLink);
            UserAccount user = userAccountRepository.findById(resetToken.getUserId())
                    .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                    .orElseThrow(PasswordResetService::invalidLink);
            user.changePassword(passwordEncoder.encode(newPassword));
            resetToken.markUsed(now);
            tokenRepository.markAllUnusedAsUsed(user.getId(), now);
            return user.getEmail();
        });
        // Whoever holds the mailbox has proven it; lift a lock-out on the account.
        loginThrottle.recordSuccess(email);
    }

    private static ApiException invalidLink() {
        return ApiException.badRequest("Invalid or expired reset link");
    }

    static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record PendingMail(String to, String subject, String body) {
    }
}
