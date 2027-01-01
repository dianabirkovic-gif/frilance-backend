package com.frilanceos.backend.meta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.meta.MetaGraphClient.CampaignDay;
import com.frilanceos.backend.meta.MetaGraphClient.MetaAsset;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Meta stats, stage 1 (Diana, Dec 30: «Так, 2–5 січня»): the site owner links a client to an ad
 * account from her Business Manager, and its campaigns and daily numbers land in «Таргет». Nobody
 * else's workspace can use the server's Meta token.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class MetaImportIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static final String OWNER = "meta-owner-" + UUID.randomUUID() + "@example.com";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("app.billing.free-account-emails", () -> OWNER);
        registry.add("app.meta.sync-cron", () -> "-");
    }

    @Autowired
    private TestRestTemplate rest;

    @MockBean
    private MetaGraphClient meta;

    private final LocalDate today = LocalDate.now(ZoneId.of("Europe/Kyiv"));

    @BeforeEach
    void setUp() {
        when(meta.isConfigured()).thenReturn(true);
        when(meta.adAccounts()).thenReturn(List.of(new MetaAsset("act_111", "Кав'ярня Зерно")));
        when(meta.instagramAccounts()).thenReturn(List.of(new MetaAsset("1784", "@zerno.coffee")));
        when(meta.campaignDays(eq("act_111"), any(), any())).thenReturn(List.of(
                new CampaignDay("c1", "Зимове меню", today.minusDays(2), new BigDecimal("120.50"), 5000, 3200, 80,
                        6, new BigDecimal("900")),
                new CampaignDay("c1", "Зимове меню", today.minusDays(1), new BigDecimal("100"), 4000, 2500, 60, 4,
                        BigDecimal.ZERO),
                new CampaignDay("c2", "Заявки на каву", today.minusDays(1), new BigDecimal("50"), 1000, 900, 20, 2,
                        BigDecimal.ZERO)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theOwnerLinksAClientAndTheCampaignsArriveInTarget() {
        HttpHeaders owner = register(OWNER, WorkMode.AGENCY);
        assertThat(send(owner, HttpMethod.GET, "/api/v1/meta/status", null).getBody()).containsEntry("available", true);

        Map<String, Object> accounts = send(owner, HttpMethod.GET, "/api/v1/meta/accounts", null).getBody();
        assertThat((List<Map<String, Object>>) accounts.get("adAccounts")).extracting(a -> a.get("id"))
                .containsExactly("act_111");

        String clientId = newClient(owner);
        ResponseEntity<Map> unknown = send(owner, HttpMethod.PUT, "/api/v1/meta/clients/" + clientId,
                Map.of("adAccountId", "act_999"));
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(send(owner, HttpMethod.PUT, "/api/v1/meta/clients/" + clientId,
                Map.of("adAccountId", "act_111", "instagramAccountId", "1784")).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(send(owner, HttpMethod.GET, "/api/v1/meta/clients/" + clientId, null).getBody())
                .containsEntry("adAccountId", "act_111").containsEntry("instagramAccountId", "1784");

        Map<String, Object> first = send(owner, HttpMethod.POST, "/api/v1/meta/sync", null).getBody();
        assertThat(first).containsEntry("clients", 1).containsEntry("campaigns", 2).containsEntry("days", 3);
        // A second run updates the same rows instead of adding new ones.
        send(owner, HttpMethod.POST, "/api/v1/meta/sync", null);

        Map<String, Object> list = send(owner, HttpMethod.GET, "/api/v1/target/campaigns?clientId=" + clientId, null)
                .getBody();
        List<Map<String, Object>> campaigns = (List<Map<String, Object>>) list.get("campaigns");
        assertThat(campaigns).extracting(c -> c.get("name")).containsExactlyInAnyOrder("Зимове меню", "Заявки на каву");
        String winter = (String) campaigns.stream().filter(c -> "Зимове меню".equals(c.get("name"))).findFirst()
                .orElseThrow().get("id");
        Map<String, Object> stats = send(owner, HttpMethod.GET, "/api/v1/target/campaigns/" + winter + "/stats", null)
                .getBody();
        assertThat(stats.toString()).contains("120.5").contains("900");
        assertThat((List<?>) stats.values().stream().filter(List.class::isInstance).findFirst().orElseThrow())
                .hasSize(2);
    }

    @Test
    void anotherWorkspaceCannotUseTheToken() {
        HttpHeaders stranger = register("stranger-" + UUID.randomUUID() + "@example.com", WorkMode.FREELANCER);
        assertThat(send(stranger, HttpMethod.GET, "/api/v1/meta/status", null).getBody())
                .containsEntry("available", false);
        assertThat(send(stranger, HttpMethod.GET, "/api/v1/meta/accounts", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(send(stranger, HttpMethod.POST, "/api/v1/meta/sync", null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        String clientId = newClient(stranger);
        assertThat(send(stranger, HttpMethod.PUT, "/api/v1/meta/clients/" + clientId,
                Map.of("adAccountId", "act_111")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private HttpHeaders register(String email, WorkMode mode) {
        AuthResponse auth = rest.postForObject("/api/v1/auth/register",
                new RegisterRequest(email, "password123", "Власниця", mode), AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        return headers;
    }

    private String newClient(HttpHeaders headers) {
        return (String) send(headers, HttpMethod.POST, "/api/v1/clients", Map.of("name", "Зерно", "status", "ACTIVE",
                "contactName", "Олена", "contactPhone", "+380000000000", "contactEmail", "zerno@example.com"))
                .getBody().get("id");
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> send(HttpHeaders headers, HttpMethod method, String path, Object body) {
        return rest.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }
}
