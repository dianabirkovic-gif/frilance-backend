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

        ResponseEntity<List> noPeople = restTemplate.exchange(url("/api/v1/clients/" + clientId + "/portal-people"),
                HttpMethod.GET, new HttpEntity<>(headers), List.class);
        assertThat(noPeople.getBody()).isEmpty();
        Map<String, Object> person = post(headers, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true));
        String personId = (String) person.get("id");
        String token = (String) person.get("token");
        assertThat(token).hasSizeGreaterThanOrEqualTo(40);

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
        String newToken = (String) post(headers,
                "/api/v1/clients/" + clientId + "/portal-people/" + personId + "/renew", Map.of()).get("token");
        assertThat(newToken).isNotEqualTo(token);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + token), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        restTemplate.exchange(url("/api/v1/clients/" + clientId + "/portal-people/" + personId), HttpMethod.DELETE,
                new HttpEntity<>(headers), Void.class);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + newToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    /**
     * Several people on one client's side, each with their own link: a manager who can't approve
     * or see payments, an owner who can. Each answer says who gave it, and one person's link can be
     * switched off without touching the others.
     */
    @Test
    @SuppressWarnings("unchecked")
    void severalPeopleOnTheClientsSideEachWithTheirOwnAccess() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("people-" + UUID.randomUUID() + "@example.com", "password123",
                        "Агенція", WorkMode.AGENCY),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        LocalDate today = LocalDate.now();
        String month = YearMonth.from(today).toString();
        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Готель", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "hotel@example.com")).get("id");
        String postId = (String) post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "POST", "title", "Пост про SPA",
                "scheduledDate", today.toString(), "status", "REVIEW")).get("id");

        Map<String, Object> owner = post(headers, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Олена", "role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true,
                        "canRequest", true));
        Map<String, Object> manager = post(headers, "/api/v1/clients/" + clientId + "/portal-people",
                Map.of("name", "Ігор", "role", "MANAGER", "canApprove", false, "seeAds", true, "seePayments", false,
                        "canRequest", true));
        String ownerToken = (String) owner.get("token");
        String managerToken = (String) manager.get("token");
        assertThat(managerToken).isNotEqualTo(ownerToken);
        ResponseEntity<List> people = restTemplate.exchange(url("/api/v1/clients/" + clientId + "/portal-people"),
                HttpMethod.GET, new HttpEntity<>(headers), List.class);
        assertThat(people.getBody()).hasSize(2);

        // The manager sees the plan, but not payments, and can't approve.
        Map<String, Object> managerView = get(new HttpHeaders(), "/api/v1/portal/" + managerToken + "?month=" + month);
        assertThat(managerView.get("viewerName")).isEqualTo("Ігор");
        assertThat(managerView.get("financeEnabled")).isEqualTo(false);
        assertThat(managerView.get("canApprove")).isEqualTo(false);
        assertThat((List<Object>) managerView.get("posts")).hasSize(1);
        assertThat(restTemplate.exchange(url("/api/v1/portal/" + managerToken + "/posts/" + postId + "/decision"),
                HttpMethod.POST, new HttpEntity<>(Map.of("decision", "APPROVE")), String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // The manager's request and the owner's approval each say who gave them.
        ResponseEntity<Map> request = restTemplate.exchange(url("/api/v1/portal/" + managerToken + "/requests"),
                HttpMethod.POST, new HttpEntity<>(Map.of("title", "Сторіс про Новий рік", "urgent", false)), Map.class);
        assertThat(request.getBody().get("requestedBy")).isEqualTo("Ігор, менеджер");
        Map<String, Object> approved = post(new HttpHeaders(),
                "/api/v1/portal/" + ownerToken + "/posts/" + postId + "/decision", Map.of("decision", "APPROVE"));
        assertThat(approved.get("clientDecidedBy")).isEqualTo("Олена, власник");

        // The agency gives the manager approvals, then switches the manager off alone.
        String managerId = (String) manager.get("id");
        ResponseEntity<Map> changed = restTemplate.exchange(
                url("/api/v1/clients/" + clientId + "/portal-people/" + managerId), HttpMethod.PUT,
                new HttpEntity<>(Map.of("name", "Ігор", "role", "MANAGER", "canApprove", true, "seeAds", true,
                        "seePayments", false, "canRequest", true), headers), Map.class);
        assertThat(changed.getBody().get("canApprove")).isEqualTo(true);

        // Back to the client for another look: now the manager asks for changes. Every answer is
        // kept, with who gave it, for the cabinet and for the team.
        restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/status"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "REVIEW"), headers), Map.class);
        Map<String, Object> changes = post(new HttpHeaders(),
                "/api/v1/portal/" + managerToken + "/posts/" + postId + "/decision",
                Map.of("decision", "REQUEST_CHANGES", "comment", "Додайте ціну"));
        assertThat(changes.get("clientDecidedBy")).isEqualTo("Ігор, менеджер");
        List<Map<String, Object>> answers = (List<Map<String, Object>>) changes.get("decisions");
        assertThat(answers).extracting(answer -> answer.get("by")).containsExactly("Олена, власник", "Ігор, менеджер");
        assertThat(answers).extracting(answer -> answer.get("decision"))
                .containsExactly("APPROVED", "CHANGES_REQUESTED");
        assertThat(answers.get(1).get("comment")).isEqualTo("Додайте ціну");
        ResponseEntity<List> teamView = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + postId + "/client-decisions"), HttpMethod.GET,
                new HttpEntity<>(headers), List.class);
        assertThat((List<Map<String, Object>>) teamView.getBody()).extracting(answer -> answer.get("by"))
                .containsExactly("Олена, власник", "Ігор, менеджер");

        restTemplate.exchange(url("/api/v1/clients/" + clientId + "/portal-people/" + managerId), HttpMethod.DELETE,
                new HttpEntity<>(headers), Void.class);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + managerToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + ownerToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    /**
     * «Новий запит» and «Домовленості»: the client sends an urgent request from the cabinet, the
     * team sees it on the client and at the top of «На сьогодні» and works it through, and the
     * agreements the team writes show in the cabinet read-only.
     */
    @Test
    @SuppressWarnings("unchecked")
    void clientSendsARequestTheTeamWorksItAndTheAgreementsShowInTheCabinet() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("requests-" + UUID.randomUUID() + "@example.com", "password123",
                        "Агенція", WorkMode.AGENCY),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Ресторан Віче", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "viche@example.com")).get("id");
        String token = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-people", Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true)).get("token");

        // An empty request is refused; a real one lands as NEW.
        ResponseEntity<String> empty = restTemplate.exchange(url("/api/v1/portal/" + token + "/requests"),
                HttpMethod.POST, new HttpEntity<>(Map.of("title", "  ", "urgent", true)), String.class);
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map> created = restTemplate.exchange(url("/api/v1/portal/" + token + "/requests"),
                HttpMethod.POST, new HttpEntity<>(Map.of("title", "Банер про пошук персоналу",
                        "details", "Шукаємо офіціантів, запустити рекламу до п'ятниці", "urgent", true)), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String requestId = (String) created.getBody().get("id");
        assertThat(created.getBody().get("status")).isEqualTo("NEW");

        // The team sees it on the client and, being urgent, at the top of «На сьогодні».
        ResponseEntity<List> onClient = restTemplate.exchange(url("/api/v1/clients/" + clientId + "/requests"),
                HttpMethod.GET, new HttpEntity<>(headers), List.class);
        assertThat(onClient.getBody()).hasSize(1);
        Map<String, Object> dashboard = get(headers, "/api/v1/dashboard/overview");
        List<Map<String, Object>> today = (List<Map<String, Object>>) dashboard.get("today");
        assertThat(today).isNotEmpty();
        assertThat(today.get(0).get("kind")).isEqualTo("CLIENT_REQUEST");
        assertThat(today.get(0).get("title")).isEqualTo("Банер про пошук персоналу");
        assertThat(today.get(0).get("detail")).isEqualTo("URGENT");

        // «Не можемо виконати» needs a reason.
        ResponseEntity<Map> noReason = restTemplate.exchange(url("/api/v1/client-requests/" + requestId),
                HttpMethod.PATCH, new HttpEntity<>(Map.of("status", "DECLINED"), headers), Map.class);
        assertThat(noReason.getStatusCode().value()).isEqualTo(400);

        // Done: it leaves «На сьогодні», and the client sees where it stands.
        ResponseEntity<Map> done = restTemplate.exchange(url("/api/v1/client-requests/" + requestId),
                HttpMethod.PATCH, new HttpEntity<>(Map.of("status", "DONE"), headers), Map.class);
        assertThat(done.getBody().get("status")).isEqualTo("DONE");
        today = (List<Map<String, Object>>) get(headers, "/api/v1/dashboard/overview").get("today");
        assertThat(today).noneMatch(item -> "CLIENT_REQUEST".equals(item.get("kind")));

        // Agreements: written by the team, shown in the cabinet; blank clears them.
        ResponseEntity<Map> saved = restTemplate.exchange(url("/api/v1/clients/" + clientId + "/agreement"),
                HttpMethod.PUT, new HttpEntity<>(Map.of("text", "Сторіс на тиждень наперед, щопонеділка"), headers),
                Map.class);
        assertThat(saved.getBody().get("text")).isEqualTo("Сторіс на тиждень наперед, щопонеділка");
        Map<String, Object> cabinet = get(new HttpHeaders(), "/api/v1/portal/" + token);
        assertThat(cabinet.get("agreements")).isEqualTo("Сторіс на тиждень наперед, щопонеділка");
        List<Map<String, Object>> requests = (List<Map<String, Object>>) cabinet.get("requests");
        assertThat(requests).singleElement().satisfies(r -> assertThat(r.get("status")).isEqualTo("DONE"));
        restTemplate.exchange(url("/api/v1/clients/" + clientId + "/agreement"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("text", " "), headers), Map.class);
        assertThat(get(new HttpHeaders(), "/api/v1/portal/" + token).get("agreements")).isNull();

        // The cabinet can't touch the team's endpoints.
        assertThat(restTemplate.exchange(url("/api/v1/clients/" + clientId + "/agreement"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("text", "хак")), String.class).getStatusCode().is4xxClientError()).isTrue();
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
