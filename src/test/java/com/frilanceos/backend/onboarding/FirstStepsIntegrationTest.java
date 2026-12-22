package com.frilanceos.backend.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.mail.OutgoingMail;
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

/** «Перші кроки»: ticked from what is in the account, gone once the owner closes it. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class FirstStepsIntegrationTest {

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
    @SuppressWarnings("unchecked")
    void aNewAgencySeesItsFirstStepsTickedFromItsOwnData() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"), new RegisterRequest(
                "steps-" + UUID.randomUUID() + "@example.com", "password123", "Діана", WorkMode.AGENCY),
                AuthResponse.class);
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(auth.accessToken());

        Map<String, Object> steps = send(h, HttpMethod.GET, "/api/v1/me/first-steps", null).getBody();
        assertThat(steps).containsEntry("show", true);
        assertThat((List<Map<String, Object>>) steps.get("steps")).extracting(step -> step.get("key"))
                .containsExactly("CLIENT", "POST", "CABINET", "TELEGRAM", "TEAM", "PAYMENT_DETAILS");
        assertThat((List<Map<String, Object>>) steps.get("steps")).allMatch(step -> step.get("done").equals(false));

        send(h, HttpMethod.POST, "/api/v1/clients", Map.of("name", "Кав'ярня", "status", "ACTIVE",
                "contactName", "Олена", "contactPhone", "+380000000000", "contactEmail", "cafe@example.com"));
        Map<String, Object> after = send(h, HttpMethod.GET, "/api/v1/me/first-steps", null).getBody();
        assertThat(((List<Map<String, Object>>) after.get("steps")).get(0)).containsEntry("done", true);

        send(h, HttpMethod.POST, "/api/v1/me/first-steps/hide", null);
        assertThat(send(h, HttpMethod.GET, "/api/v1/me/first-steps", null).getBody()).containsEntry("show", false);
    }

    @SuppressWarnings("rawtypes")
    private ResponseEntity<Map> send(HttpHeaders h, HttpMethod method, String path, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, h), Map.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
