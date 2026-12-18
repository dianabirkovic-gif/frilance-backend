package com.frilanceos.backend.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.billing.dto.FeedbackRequest;
import com.frilanceos.backend.billing.dto.SubscriptionResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Plans, the 14-day trial and the one-time review bonus
 * (freelance-all/new-requirements.md, "Plans, trial and review bonus").
 * Requires a local Docker daemon.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class BillingIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.billing.free-account-emails", () -> " Owner-Free@Example.com , ");
    }

    private static final String HONEST_REVIEW = "Зручно вести контент-план, але хочеться темну тему.";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    private String register(WorkMode mode) {
        ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/v1/auth/register",
                new RegisterRequest("billing-" + UUID.randomUUID() + "@example.com", "password",
                        "Тестова Людина", mode), AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().accessToken();
    }

    private HttpHeaders auth(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private SubscriptionResponse subscription(String token) {
        ResponseEntity<SubscriptionResponse> response = restTemplate.exchange("/api/v1/billing/subscription",
                HttpMethod.GET, new HttpEntity<>(auth(token)), SubscriptionResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private <T> ResponseEntity<T> feedback(String token, String text, Class<T> type) {
        return restTemplate.exchange("/api/v1/billing/feedback", HttpMethod.POST,
                new HttpEntity<>(new FeedbackRequest(text), auth(token)), type);
    }

    @Test
    void aNewFreelancerStartsA14DayTrialAt299() {
        SubscriptionResponse s = subscription(register(WorkMode.FREELANCER));

        assertThat(s.plan()).isEqualTo(Plan.FREELANCER);
        assertThat(s.priceUah()).isEqualTo(299);
        assertThat(s.status()).isEqualTo(SubscriptionStatus.TRIAL);
        assertThat(s.daysLeft()).isEqualTo(14);
        assertThat(s.paidUntil()).isNull();
        assertThat(s.reviewBonusAvailable()).isTrue();
        assertThat(s.reviewBonusDays()).isEqualTo(14);
    }

    @Test
    void aNewAgencyIsOnTheAgencyPlanAt699() {
        SubscriptionResponse s = subscription(register(WorkMode.AGENCY));

        assertThat(s.plan()).isEqualTo(Plan.AGENCY);
        assertThat(s.priceUah()).isEqualTo(699);
        assertThat(s.status()).isEqualTo(SubscriptionStatus.TRIAL);
    }

    @Test
    void theFirstReviewAddsTwoWeeksAndLaterOnesDoNot() {
        String token = register(WorkMode.FREELANCER);
        SubscriptionResponse before = subscription(token);

        ResponseEntity<SubscriptionResponse> first = feedback(token, HONEST_REVIEW, SubscriptionResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().trialEndsAt()).isEqualTo(before.trialEndsAt().plus(Duration.ofDays(14)));
        assertThat(first.getBody().daysLeft()).isEqualTo(28);
        assertThat(first.getBody().reviewBonusAvailable()).isFalse();

        ResponseEntity<SubscriptionResponse> second = feedback(token, "Ще один відгук, теж чесний і корисний.",
                SubscriptionResponse.class);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody().trialEndsAt()).isEqualTo(first.getBody().trialEndsAt());
    }

    @Test
    void aReviewPaddedWithSpacesIsTooShort() {
        String token = register(WorkMode.FREELANCER);

        assertThat(feedback(token, "ок" + " ".repeat(30), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(subscription(token).reviewBonusAvailable()).isTrue();
    }

    @Test
    void reviewsAreCappedPerDay() {
        String token = register(WorkMode.FREELANCER);
        for (int i = 0; i < SubscriptionService.MAX_FEEDBACK_PER_DAY; i++) {
            assertThat(feedback(token, HONEST_REVIEW + " " + i, String.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }
        assertThat(feedback(token, HONEST_REVIEW, String.class).getStatusCode())
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void anAccountFromBeforeSubscriptionsGetsATrialOnFirstLook() {
        String email = "legacy-" + UUID.randomUUID() + "@example.com";
        userAccountRepository.save(new UserAccount(email, passwordEncoder.encode("password"), "Стара Людина",
                Role.OWNER, WorkMode.AGENCY, null));
        String token = restTemplate.postForEntity("/api/v1/auth/login", new LoginRequest(email, "password"),
                AuthResponse.class).getBody().accessToken();

        SubscriptionResponse s = subscription(token);
        assertThat(s.plan()).isEqualTo(Plan.AGENCY);
        assertThat(s.status()).isEqualTo(SubscriptionStatus.TRIAL);
        assertThat(s.daysLeft()).isEqualTo(14);
    }

    @Test
    void anOwnerOnTheFreeListIsFreeForGoodAndOthersAreNot() {
        ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/v1/auth/register",
                new RegisterRequest("owner-free@example.com", "password", "Власниця", WorkMode.AGENCY),
                AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(subscription(response.getBody().accessToken()).status()).isEqualTo(SubscriptionStatus.FREE);
        assertThat(subscription(register(WorkMode.AGENCY)).status()).isEqualTo(SubscriptionStatus.TRIAL);
    }

    @Test
    void theSubscriptionNeedsASignIn() {
        assertThat(restTemplate.getForEntity("/api/v1/billing/subscription", String.class).getStatusCode().value())
                .isIn(401, 403);
    }
}
