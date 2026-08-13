package com.frilanceos.backend.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.ClaimInviteRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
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
 * Exercises the whole stack (auth -> JWT -> tenant-scoped dashboard read)
 * against a real Postgres container. Requires a local Docker daemon; skip
 * with -DexcludedGroups if none is available (see this repo's README).
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class DashboardOverviewIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    /** See TeamIntegrationTest — HttpURLConnection aborts on a 401 carrying a body. */
    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void newFreelancerSeesAnEmptyButWellFormedOverview() {
        RegisterRequest register = new RegisterRequest(
                "freelancer-" + UUID.randomUUID() + "@example.com", "password123", "Тестовий Фрілансер",
                WorkMode.FREELANCER);
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"), register, AuthResponse.class);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());

        ResponseEntity<DashboardOverviewResponse> response = restTemplate.exchange(
                url("/api/v1/dashboard/overview"), org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(headers), DashboardOverviewResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().attentionItems()).isEmpty();
        assertThat(response.getBody().financeSummary().rows()).hasSize(3);
    }

    /**
     * Overview is the one screen every member lands on, and most of it is
     * drawn from sections they may not have been granted. Registering an
     * owner (who is the tenant, so everything is theirs) is what the test
     * above does and it can never catch this — the panels have to be checked
     * as an actual invited member.
     *
     * <p>The revenue hero and the ledger's amounts are the ones that matter:
     * they are finance data sitting on a screen whose Finance panel correctly
     * says "no access" right underneath them.
     */
    @Test
    void aMemberWithoutAGrantGetsNoneOfThatSectionsPanels() {
        AuthResponse owner = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123",
                        "Власниця", WorkMode.AGENCY),
                AuthResponse.class);

        String email = "smm-" + UUID.randomUUID() + "@example.com";
        Map<AppSection, AccessLevel> noneEverywhere = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            noneEverywhere.put(section, AccessLevel.NONE);
        }

        HttpHeaders ownerHeaders = new HttpHeaders();
        ownerHeaders.setBearerAuth(owner.accessToken());
        InviteTeamMemberResponse invite = restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Обмежена СММ", email, Role.SMM, noneEverywhere),
                        ownerHeaders),
                InviteTeamMemberResponse.class).getBody();
        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.inviteToken(), "memberpass1"), AuthResponse.class);

        HttpHeaders memberHeaders = new HttpHeaders();
        memberHeaders.setBearerAuth(member.accessToken());
        DashboardOverviewResponse overview = restTemplate.exchange(url("/api/v1/dashboard/overview"),
                HttpMethod.GET, new HttpEntity<>(memberHeaders), DashboardOverviewResponse.class).getBody();

        assertThat(overview).isNotNull();
        assertThat(overview.revenue()).isNull();
        assertThat(overview.financeSummary().rows()).isEmpty();
        assertThat(overview.attentionItems()).isEmpty();
        assertThat(overview.contentPlanWeek()).isEmpty();
        // The roster is owner-only, and the workload panel is the roster with
        // load percentages attached.
        assertThat(overview.teamWorkload()).isEmpty();
        assertThat(overview.eventLedger())
                .allSatisfy(entry -> assertThat(entry.amount()).isNull());
    }

    @Test
    void unauthenticatedRequestIsRejected() {
        ResponseEntity<String> response = restTemplate.getForEntity(url("/api/v1/dashboard/overview"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}