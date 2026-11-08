package com.frilanceos.backend.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import java.util.UUID;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A caller's malformed input is the caller's error: 400, never the catch-all
 * 500 (which also logs a stack trace as if the server had failed).
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class MalformedRequestIntegrationTest {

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

    private HttpHeaders authorizedJson() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123", "Власниця",
                        WorkMode.AGENCY),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private ResponseEntity<ApiError> send(HttpMethod method, String path, String body, HttpHeaders headers) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, headers), ApiError.class);
    }

    @Test
    void anEnumValueThatDoesNotExistIsABadRequest() {
        ResponseEntity<ApiError> response = send(HttpMethod.POST, "/api/v1/clients",
                "{\"name\":\"К\",\"niche\":\"Н\",\"status\":\"ACTIVE\",\"stage\":\"NOT_A_STAGE\","
                        + "\"contactName\":\"І\",\"contactPhone\":\"+380501234567\",\"contactEmail\":\"i@example.com\"}",
                authorizedJson());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().status()).isEqualTo(400);
    }

    @Test
    void unparseableJsonIsABadRequest() {
        ResponseEntity<ApiError> response = send(HttpMethod.POST, "/api/v1/clients", "{not json", authorizedJson());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Malformed request body");
    }

    @Test
    void aMalformedPathIdIsABadRequest() {
        ResponseEntity<ApiError> response = send(HttpMethod.GET, "/api/v1/clients/not-a-uuid", null,
                authorizedJson());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
