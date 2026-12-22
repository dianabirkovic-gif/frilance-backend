package com.frilanceos.backend.contentplan;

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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Pictures and videos on a post: the team uploads them, the client sees them
 * in their cabinet only once the post is sent for approval, and they go away
 * with the file or the post.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class PostMediaIntegrationTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 0x0D, 'I', 'H', 'D', 'R', 1, 2, 3};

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
    void teamAttachesPicturesAndTheClientSeesThemOnceThePostIsSentForApproval() {
        AuthResponse auth = restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("media-" + UUID.randomUUID() + "@example.com", "password123",
                        "Фрілансерка", WorkMode.FREELANCER),
                AuthResponse.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(auth.accessToken());
        LocalDate today = LocalDate.now();
        String month = YearMonth.from(today).toString();

        String clientId = (String) post(headers, "/api/v1/clients", Map.of(
                "name", "Салон", "status", "ACTIVE", "contactName", "Олена",
                "contactPhone", "+380000000000", "contactEmail", "salon@example.com")).get("id");
        String postId = (String) post(headers, "/api/v1/content-plan/posts", Map.of(
                "clientId", clientId, "type", "CAROUSEL", "title", "Карусель з роботами",
                "scheduledDate", today.toString())).get("id");

        ResponseEntity<Map> first = upload(headers, postId, "slide-1.png", PNG);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("kind")).isEqualTo("IMAGE");
        assertThat(upload(headers, postId, "slide-2.png", PNG).getStatusCode()).isEqualTo(HttpStatus.OK);
        // A page dressed up as a picture is refused.
        assertThat(upload(headers, postId, "evil.png", "<html><script>1</script>".getBytes()).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        Map<String, Object> plan = get(headers, "/api/v1/content-plan?clientId=" + clientId + "&month=" + month);
        Map<String, Object> teamPost = ((List<Map<String, Object>>) plan.get("posts")).get(0);
        List<Map<String, Object>> media = (List<Map<String, Object>>) teamPost.get("media");
        assertThat(media).extracting(m -> m.get("name")).containsExactly("slide-1.png", "slide-2.png");
        String mediaId = (String) media.get(0).get("id");

        ResponseEntity<byte[]> bytes = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + postId + "/media/" + mediaId + "/content"), HttpMethod.GET,
                new HttpEntity<>(headers), byte[].class);
        assertThat(bytes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bytes.getBody()).isEqualTo(PNG);
        assertThat(bytes.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        // No token, no file.
        assertThat(restTemplate.getForEntity(
                url("/api/v1/content-plan/posts/" + postId + "/media/" + mediaId + "/content"), String.class)
                .getStatusCode().is4xxClientError()).isTrue();

        String token = (String) post(headers, "/api/v1/clients/" + clientId + "/portal-people", Map.of("role", "OWNER", "canApprove", true, "seeAds", true, "seePayments", true, "canRequest", true)).get("token");
        // A draft and its files stay the team's.
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + token + "/media/" + mediaId), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/status"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "REVIEW"), headers), Map.class);
        Map<String, Object> portal = get(new HttpHeaders(), "/api/v1/portal/" + token + "?month=" + month);
        Map<String, Object> clientPost = ((List<Map<String, Object>>) portal.get("posts")).get(0);
        assertThat((List<Map<String, Object>>) clientPost.get("media")).hasSize(2);
        ResponseEntity<byte[]> publicBytes = restTemplate.getForEntity(
                url("/api/v1/portal/" + token + "/media/" + mediaId), byte[].class);
        assertThat(publicBytes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(publicBytes.getBody()).isEqualTo(PNG);
        assertThat(publicBytes.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(publicBytes.getHeaders().getFirst("Content-Security-Policy")).contains("sandbox");

        // Removing a file takes it out of the cabinet too.
        restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/media/" + mediaId), HttpMethod.DELETE,
                new HttpEntity<>(headers), Void.class);
        assertThat(restTemplate.getForEntity(url("/api/v1/portal/" + token + "/media/" + mediaId), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // The post goes, and its remaining file with it.
        ResponseEntity<Void> deleted = restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId),
                HttpMethod.DELETE, new HttpEntity<>(headers), Void.class);
        assertThat(deleted.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(((List<?>) get(headers, "/api/v1/content-plan?clientId=" + clientId + "&month=" + month)
                .get("posts"))).isEmpty();
    }

    private ResponseEntity<Map> upload(HttpHeaders auth, String postId, String filename, byte[] bytes) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(auth);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return restTemplate.exchange(url("/api/v1/content-plan/posts/" + postId + "/media"), HttpMethod.POST,
                new HttpEntity<>(form, headers), Map.class);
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
