package com.frilanceos.backend.portal;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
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
 * The client cabinet end to end: the agency makes a link, the client opens it
 * without an account, sees only what was sent for approval or later, answers
 * a post, and loses access once the link is replaced.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ClientPortalIntegrationTest {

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

    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @SuppressWarnings("unchecked")
    void clientSeesTheirPlanAndAdsAnswersAPostAndLosesAccessWhenTheLinkIsReplaced() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("portal-" + UUID.randomUUID() + "@example.com", "password123",
                        "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        LocalDate today = LocalDate.now();
        String month = YearMonth.from(today).toString();

        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Кав'ярня", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "cafe@example.com")).get("id");
        String otherClientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Інший клієнт", "status", "ACTIVE", "contactName", "Іван",
                "contactPhone", "+380000000001", "contactEmail", "other@example.com")).get("id");

        Map<String, Object> review = post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "REELS", "title", "Reels з новим меню",
                "scheduledDate", today.toString(), "status", "REVIEW",
                "note", "<p>Внутрішній бриф</p>", "caption", "Нове меню вже тут!"));
        post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "STORIES", "title", "Чернетка сторіс",
                "scheduledDate", today.toString()));
        post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", otherClientId, "type", "POST", "title", "Чужий пост",
                "scheduledDate", today.toString(), "status", "REVIEW"));
        String campaignId = (String) post(headers, "/api/v1/target/campaigns", Map.of(
                "clientId", clientId, "name", "Святкова кампанія", "platform", "META",
                "startDate", today.withDayOfMonth(1).toString())).get("id");
        ResponseEntity<Map> stat = restTemplate.exchange(url("/api/v1/target/campaigns/" + campaignId + "/stats"),
                HttpMethod.PUT, new HttpEntity<>(Map.of("statDate", today.toString(), "spend", "500",
                        "impressions", 10000, "reach", 8000, "clicks", 200, "leads", 10), headers), Map.class);
        assertThat(stat.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> noLink = get(headers, "/api/v1/clients/" + clientId + "/portal-link");
        assertThat(noLink.get("active")).isEqualTo(false);
        String token = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-link", Map.of()).get("token");
        assertThat(token).hasSizeGreaterThanOrEqualTo(40);
        assertThat(get(headers, "/api/v1/clients/" + clientId + "/portal-link").get("token")).isEqualTo(token);

        // The client opens it with no account at all.
        Map<String, Object> portal = get(new HttpHeaders(), "/api/v1/portal/" + token + "?month=" + month);
        assertThat(portal.get("clientName")).isEqualTo("Кав'ярня");
        assertThat(portal.get("agencyName")).isNotNull();
        List<Map<String, Object>> posts = (List<Map<String, Object>>) portal.get("posts");
        assertThat(posts).extracting(p -> p.get("title")).containsExactly("Reels з новим меню");
        assertThat(posts.get(0).get("caption")).isEqualTo("Нове меню вже тут!");
        assertThat(posts.get(0)).doesNotContainKeys("note", "authorName", "rating");
        List<Map<String, Object>> campaigns = (List<Map<String, Object>>) portal.get("campaigns");
        assertThat(campaigns).extracting(c -> c.get("name")).containsExactly("Святкова кампанія");
        assertThat(((Map<String, Object>) campaigns.get(0).get("metrics")).get("leads")).isEqualTo(10);

        String reviewId = (String) review.get("id");
        ResponseEntity<String> noComment = restTemplate.exchange(
                url("/api/v1/portal/" + token + "/posts/" + reviewId + "/decision"), HttpMethod.POST,
                new HttpEntity<>(Map.of("decision", "REQUEST_CHANGES")), String.class);
        assertThat(noComment.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> answered = post(new HttpHeaders(),
                "/api/v1/portal/" + token + "/posts/" + reviewId + "/decision",
                Map.of("decision", "REQUEST_CHANGES", "comment", "Додайте ціну на каву"));
        assertThat(answered.get("clientDecision")).isEqualTo("CHANGES_REQUESTED");

        // The team sees the answer on the post, now back in drafts.
        Map<String, Object> plan = get(headers, "/api/v1/content-plan?clientId=" + clientId + "&month=" + month);
        Map<String, Object> teamPost = ((List<Map<String, Object>>) plan.get("posts")).stream()
                .filter(p -> p.get("id").equals(reviewId)).findFirst().orElseThrow();
        assertThat(teamPost.get("status")).isEqualTo("DRAFT");
        assertThat(teamPost.get("clientComment")).isEqualTo("Додайте ціну на каву");

        // Another client's post can't be answered through this link.
        String otherPostId = ((List<Map<String, Object>>) get(headers,
                "/api/v1/content-plan?clientId=" + otherClientId + "&month=" + month).get("posts"))
                .get(0).get("id").toString();
        assertThat(restTemplate.exchange(url("/api/v1/portal/" + token + "/posts/" + otherPostId + "/decision"),
                HttpMethod.POST, new HttpEntity<>(Map.of("decision", "APPROVE")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // Sent for approval again, then approved: the post is ready.
        restTemplate.exchange(url("/api/v1/content-plan/posts/" + reviewId + "/status"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "REVIEW"), headers), Map.class);
        Map<String, Object> approved = post(new HttpHeaders(),
                "/api/v1/portal/" + token + "/posts/" + reviewId + "/decision", Map.of("decision", "APPROVE"));
        assertThat(approved.get("status")).isEqualTo("READY");

        // A new link replaces the old one.
        String newToken = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-link", Map.of()).get("token");
        assertThat(newToken).isNotEqualTo(token);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + token), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        restTemplate.exchange(url("/api/v1/clients/" + clientId + "/portal-link"), HttpMethod.DELETE,
                new HttpEntity<>(headers), Void.class);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + newToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(HttpHeaders headers, String path) {
        ResponseEntity<Map> response = restTemplate.exchange(url(path), HttpMethod.GET,
                new HttpEntity<>(headers), Map.class);
        assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(HttpHeaders headers, String path, Map<String, Object> body) {
        ResponseEntity<Map> response = restTemplate.exchange(url(path), HttpMethod.POST,
                new HttpEntity<>(body, headers), Map.class);
        assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
