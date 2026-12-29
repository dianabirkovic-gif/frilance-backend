package com.frilanceos.backend.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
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

/** «Аналітика» → content (Diana, Dec 29): one month of posts in numbers, for an agency and a freelancer. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ContentAnalyticsIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @MockBean
    private OutgoingMail mail;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void countsAMonthOfPostsForAnAgency() {
        countsAMonth(WorkMode.AGENCY);
    }

    @Test
    void countsAMonthOfPostsForAFreelancer() {
        countsAMonth(WorkMode.FREELANCER);
    }

    @SuppressWarnings("unchecked")
    private void countsAMonth(WorkMode mode) {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "an-" + UUID.randomUUID() + "@example.com", "password123", "Діана Тест", mode), AuthResponse.class);
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(auth.accessToken());
        String hotel = (String) send(h, HttpMethod.POST, "/api/v1/clients", client("Готель")).getBody().get("id");
        String cafe = (String) send(h, HttpMethod.POST, "/api/v1/clients", client("Кав'ярня")).getBody().get("id");
        String token = (String) send(h, HttpMethod.POST, "/api/v1/clients/" + hotel + "/portal-people",
                Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true))
                .getBody().get("token");

        LocalDate day = YearMonth.now().atDay(10);
        String published = post(h, hotel, "Опублікований", "REELS", day);
        send(h, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + published + "/status", Map.of("status", "PUBLISHED"));
        send(h, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + published + "/rating", Map.of("rating", 3));
        String approved = post(h, hotel, "Погоджено одразу", "POST", day);
        send(h, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + approved + "/status", Map.of("status", "REVIEW"));
        send(null, HttpMethod.POST, "/api/v1/portal/" + token + "/posts/" + approved + "/decision",
                Map.of("decision", "APPROVE"));
        String changed = post(h, hotel, "З правками", "POST", day);
        send(h, HttpMethod.PATCH, "/api/v1/content-plan/posts/" + changed + "/status", Map.of("status", "REVIEW"));
        send(null, HttpMethod.POST, "/api/v1/portal/" + token + "/posts/" + changed + "/decision",
                Map.of("decision", "REQUEST_CHANGES", "comment", "Інше фото"));
        post(h, cafe, "Чернетка", "STORIES", day);
        post(h, cafe, "Наступний місяць", "STORIES", day.plusMonths(1));

        Map<String, Object> all = send(h, HttpMethod.GET, "/api/v1/analytics/content?month=" + YearMonth.now(), null)
                .getBody();
        Map<String, Object> totals = (Map<String, Object>) all.get("totals");
        assertThat(totals).containsEntry("planned", 4).containsEntry("published", 1).containsEntry("inWork", 3)
                .containsEntry("rated", 1).containsEntry("sentToClient", 2).containsEntry("approvedFirstTime", 1)
                .containsEntry("withChanges", 1);
        assertThat(((Number) totals.get("averageRating")).doubleValue()).isEqualTo(3.0);
        assertThat((Map<String, Object>) all.get("byType")).containsEntry("POST", 2).containsEntry("REELS", 1)
                .containsEntry("STORIES", 1);
        assertThat((List<Map<String, Object>>) all.get("byClient")).hasSize(2);
        List<Map<String, Object>> list = (List<Map<String, Object>>) all.get("published");
        assertThat(list).singleElement().satisfies(p -> assertThat(p).containsEntry("title", "Опублікований")
                .containsEntry("clientName", "Готель"));

        Map<String, Object> cafeOnly = send(h, HttpMethod.GET,
                "/api/v1/analytics/content?month=" + YearMonth.now() + "&clientId=" + cafe, null).getBody();
        assertThat((Map<String, Object>) cafeOnly.get("totals")).containsEntry("planned", 1)
                .containsEntry("published", 0);
        assertThat(((Map<String, Object>) cafeOnly.get("totals")).get("averageRating")).isNull();
    }

    private String post(HttpHeaders h, String clientId, String title, String type, LocalDate date) {
        return (String) send(h, HttpMethod.POST, "/api/v1/content-plan/posts", Map.of("clientId", clientId,
                "type", type, "title", title, "scheduledDate", date.toString(), "status", "DRAFT")).getBody().get("id");
    }

    private Map<String, Object> client(String name) {
        return new HashMap<>(Map.of("name", name, "niche", "Ніша", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380501234567", "contactEmail", "client@example.com", "stage", "INTRO",
                "assigneeIds", List.of()));
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> send(HttpHeaders h, HttpMethod method, String path, Object body) {
        ResponseEntity<Map> response = restTemplate.exchange(url(path), method,
                new HttpEntity<>(body, h == null ? new HttpHeaders() : h), Map.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(path + " " + response.getBody()).isTrue();
        return response;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
