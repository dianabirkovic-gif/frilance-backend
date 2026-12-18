package com.frilanceos.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.PasswordResetConfirmRequest;
import com.frilanceos.backend.auth.dto.PasswordResetRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Self-service password reset (freelance-all/new-requirements.md, "Self-service
 * sign-up and password reset"): the same 204 for known and unknown e-mails, a
 * working single-use link, expiry, the per-hour cap, and no reset for an
 * unclaimed invite. Requires a local Docker daemon.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "app.public-url=https://app.test")
class PasswordResetIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    private static final Pattern LINK = Pattern.compile("https://app\\.test/reset-password\\?token=([A-Za-z0-9_-]+)");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PasswordResetTokenRepository tokenRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @MockBean
    private OutgoingMail outgoingMail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        clearInvocations(outgoingMail);
    }

    private String register() {
        String email = "reset-" + UUID.randomUUID() + "@example.com";
        ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/v1/auth/register",
                new RegisterRequest(email, "old-password", "Тестова Людина", WorkMode.FREELANCER), AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return email;
    }

    private HttpStatus requestReset(String email) {
        return HttpStatus.valueOf(restTemplate.postForEntity("/api/v1/auth/password-reset/request",
                new PasswordResetRequest(email), Void.class).getStatusCode().value());
    }

    private String mailedToken(String email) {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(outgoingMail, timeout(5000)).send(eq(email), anyString(), body.capture());
        Matcher m = LINK.matcher(body.getValue());
        assertThat(m.find()).as("mail contains a reset link").isTrue();
        return m.group(1);
    }

    private HttpStatus confirm(String token, String newPassword) {
        return HttpStatus.valueOf(restTemplate.postForEntity("/api/v1/auth/password-reset/confirm",
                new PasswordResetConfirmRequest(token, newPassword), String.class).getStatusCode().value());
    }

    private HttpStatus login(String email, String password) {
        return HttpStatus.valueOf(restTemplate.postForEntity("/api/v1/auth/login",
                new LoginRequest(email, password), String.class).getStatusCode().value());
    }

    @Test
    void aMailedLinkSetsANewPasswordOnce() {
        String email = register();
        assertThat(requestReset(email)).isEqualTo(HttpStatus.NO_CONTENT);
        String token = mailedToken(email);

        assertThat(confirm(token, "new-password")).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(login(email, "new-password")).isEqualTo(HttpStatus.OK);
        assertThat(login(email, "old-password")).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Single use.
        assertThat(confirm(token, "another-password")).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(login(email, "new-password")).isEqualTo(HttpStatus.OK);
    }

    @Test
    void usingOneLinkBurnsTheOtherOutstandingOnes() {
        String email = register();
        requestReset(email);
        String first = mailedToken(email);
        clearInvocations(outgoingMail);
        requestReset(email);
        String second = mailedToken(email);

        assertThat(confirm(second, "new-password")).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(confirm(first, "hijack-password")).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(login(email, "new-password")).isEqualTo(HttpStatus.OK);
    }

    @Test
    void unknownEmailGetsTheSameAnswerAndNoMail() {
        assertThat(requestReset("nobody-" + UUID.randomUUID() + "@example.com")).isEqualTo(HttpStatus.NO_CONTENT);
        verify(outgoingMail, after(500).never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void anUnclaimedInviteCannotBeTakenOverByReset() {
        UUID ownerId = userAccountRepository.findByEmail(register()).orElseThrow().getId();
        String email = "invited-" + UUID.randomUUID() + "@example.com";
        userAccountRepository.save(new UserAccount(email, "x", "Запрошена", Role.SMM, WorkMode.AGENCY,
                ownerId, UserStatus.INVITED, "y", RoleAccessPolicy.defaultAccessFor(Role.SMM)));

        assertThat(requestReset(email)).isEqualTo(HttpStatus.NO_CONTENT);
        verify(outgoingMail, after(500).never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void anExpiredLinkIsRefused() {
        String email = register();
        UUID userId = userAccountRepository.findByEmail(email).orElseThrow().getId();
        tokenRepository.save(new PasswordResetToken(userId, PasswordResetService.sha256("expired-token"),
                Instant.now().minusSeconds(60)));

        assertThat(confirm("expired-token", "new-password")).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(login(email, "old-password")).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aGarbageTokenIsRefused() {
        assertThat(confirm("not-a-real-token", "new-password")).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void atMostThreeLinksAnHour() {
        String email = register();
        for (int i = 0; i < PasswordResetService.MAX_REQUESTS_PER_HOUR; i++) {
            assertThat(requestReset(email)).isEqualTo(HttpStatus.NO_CONTENT);
        }
        verify(outgoingMail, timeout(5000).times(PasswordResetService.MAX_REQUESTS_PER_HOUR))
                .send(eq(email), anyString(), anyString());
        clearInvocations(outgoingMail);

        assertThat(requestReset(email)).isEqualTo(HttpStatus.NO_CONTENT);
        verify(outgoingMail, after(500).never()).send(anyString(), anyString(), anyString());
    }
}
