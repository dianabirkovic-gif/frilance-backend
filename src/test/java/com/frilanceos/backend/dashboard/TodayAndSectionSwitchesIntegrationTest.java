package com.frilanceos.backend.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import java.time.LocalDate;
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
 * The «На сьогодні» block and switching whole sections off, end to end as a
 * freelancer: what is due shows up from each section, and a section that is
 * switched off disappears from the block and from its own API.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TodayAndSectionSwitchesIntegrationTest {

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
    void todayCollectsWhatIsDueAndASwitchedOffSectionDisappears() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("today-" + UUID.randomUUID() + "@example.com", "password123",
                        "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        LocalDate today = LocalDate.now();

        Map<String, Object> client = post(headers, "/api/v1/clients", Map.of(
                "name", "Кав'ярня", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "cafe@example.com"));
        String clientId = (String) client.get("id");

        Map<String, Object> reels = post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "REELS", "title", "Reels з новим меню",
                "scheduledDate", today.toString(), "status", "REVIEW",
                "platforms", List.of("INSTAGRAM", "FACEBOOK", "TIKTOK")));
        assertThat((List<String>) reels.get("platforms")).containsExactly("INSTAGRAM", "FACEBOOK", "TIKTOK");
        post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "STORIES", "title", "Сторіс з кухні",
                "scheduledDate", today.plusDays(1).toString()));
        post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "POST", "title", "Вже вийшов",
                "scheduledDate", today.toString(), "status", "PUBLISHED"));
        post(headers, "/api/v1/target/tasks", Map.of(
                "clientId", clientId, "kind", "LAUNCH", "title", "Запустити рекламу на свята",
                "dueDate", today.toString()));
        post(headers, "/api/v1/finance/entries", Map.of(
                "type", "INCOME", "amount", "5000", "entryDate", today.minusDays(5).toString(),
                "title", "Оплата за грудень", "clientId", clientId, "paymentStatus", "PENDING",
                "paymentMethod", "CARD", "dueDate", today.minusDays(1).toString()));

        List<Map<String, Object>> items = todayItems(headers);
        assertThat(items).extracting(item -> item.get("kind") + "/" + item.get("when") + "/" + item.get("title"))
                .containsExactly(
                        "PAYMENT/OVERDUE/Оплата за грудень",
                        "APPROVAL/TODAY/Reels з новим меню",
                        "TARGET_TASK/TODAY/Запустити рекламу на свята",
                        "PUBLICATION/TOMORROW/Сторіс з кухні");
        assertThat((List<String>) items.get(1).get("platforms")).containsExactly("INSTAGRAM", "FACEBOOK", "TIKTOK");
        assertThat((List<String>) items.get(3).get("platforms")).containsExactly("INSTAGRAM");

        ResponseEntity<Map> switched = restTemplate.exchange(url("/api/v1/settings/sections"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("disabled", List.of("TARGET")), headers), Map.class);
        assertThat(switched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<String>) switched.getBody().get("disabled")).containsExactly("TARGET");

        assertThat(todayItems(headers)).extracting(item -> item.get("kind"))
                .containsExactly("PAYMENT", "APPROVAL", "PUBLICATION");
        assertThat(restTemplate.exchange(url("/api/v1/target/tasks"), HttpMethod.GET,
                new HttpEntity<>(headers), String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        Map<String, Object> me = restTemplate.exchange(url("/api/v1/auth/me"), HttpMethod.GET,
                new HttpEntity<>(headers), Map.class).getBody();
        assertThat(String.valueOf(me)).contains("TARGET=NONE");

        ResponseEntity<String> both = restTemplate.exchange(url("/api/v1/settings/sections"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("disabled", List.of("TARGET", "CONTENT")), headers), String.class);
        assertThat(both.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        restTemplate.exchange(url("/api/v1/settings/sections"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("disabled", List.of()), headers), Map.class);
        assertThat(todayItems(headers)).hasSize(4);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> todayItems(HttpHeaders headers) {
        Map<String, Object> overview = restTemplate.exchange(url("/api/v1/dashboard/overview"), HttpMethod.GET,
                new HttpEntity<>(headers), Map.class).getBody();
        return (List<Map<String, Object>>) overview.get("today");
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
