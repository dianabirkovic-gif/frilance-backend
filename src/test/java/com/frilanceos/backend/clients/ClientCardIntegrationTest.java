package com.frilanceos.backend.clients;

import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.MemberAccess;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientFileDto;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientNoteDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientDetailDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientListItemDto;
import com.frilanceos.backend.common.security.JwtService;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The client card's own rules (new-requirements #30), against real Postgres and
 * the real filter chain: only the owner edits a client; each member sees their
 * own income from it and the owner sees the agency's; notes and files are shared
 * with everyone who can see the client, and with nobody else.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ClientCardIntegrationTest {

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
    @Autowired
    private UserAccountRepository userAccountRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    // ---- Helpers -----------------------------------------------------------

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private AuthResponse registerOwner() {
        return restTemplate.postForObject(url("/api/v1/auth/register"),
                new RegisterRequest("owner-" + UUID.randomUUID() + "@example.com", "password123", "Власниця",
                        WorkMode.AGENCY),
                AuthResponse.class);
    }

    private UUID tenantOf(AuthResponse owner) {
        return jwtService.parse(owner.accessToken()).userId();
    }

    private UserAccount member(UUID ownerId, String name, AccessLevel clients) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.NONE);
        }
        levels.put(AppSection.CLIENTS, clients);
        return userAccountRepository.save(new UserAccount("m-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), name, Role.SMM, WorkMode.AGENCY, ownerId,
                UserStatus.ACTIVE, null, new MemberAccess(levels)));
    }

    private String token(UserAccount account) {
        return jwtService.issueAccessToken(account);
    }

    private Map<String, Object> clientPayload(String name, List<String> assigneeIds, Integer serviceCost) {
        Map<String, Object> payload = new HashMap<>(Map.of(
                "name", name, "niche", "Ніша", "status", "ACTIVE", "contactName", "Ігор",
                "contactPhone", "+380501234567", "contactEmail", "igor@example.com", "stage", "INTRO",
                "assigneeIds", assigneeIds));
        if (serviceCost != null) {
            payload.put("serviceCost", serviceCost);
        }
        return payload;
    }

    private ClientDetailDto createClient(AuthResponse owner, List<UserAccount> staff, Integer serviceCost) {
        return restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(clientPayload("MUSE'23", staff.stream().map(a -> a.getId().toString()).toList(),
                        serviceCost), bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();
    }

    private ResponseEntity<String> exchange(String path, HttpMethod method, String token, Object body) {
        return restTemplate.exchange(url(path), method, new HttpEntity<>(body, bearer(token)), String.class);
    }

    private void payOut(AuthResponse owner, UserAccount recipient, String clientId, int amount) {
        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/finance/entries"), HttpMethod.POST,
                new HttpEntity<>(Map.of("type", "PAYOUT", "amount", amount, "entryDate", LocalDate.now().toString(),
                        "title", "Зарплата", "paymentMethod", "BANK_TRANSFER", "paymentStatus", "PAID",
                        "clientId", clientId, "recipientUserId", recipient.getId().toString()),
                        bearer(owner.accessToken())), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<ClientFileDto> upload(String clientId, String token, String filename, byte[] bytes) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return restTemplate.exchange(url("/api/v1/clients/" + clientId + "/files"), HttpMethod.POST,
                new HttpEntity<>(form, headers), ClientFileDto.class);
    }

    private ClientDetailDto detailFor(String clientId, String token) {
        return restTemplate.exchange(url("/api/v1/clients/" + clientId), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), ClientDetailDto.class).getBody();
    }

    // ---- Editing is the owner's -------------------------------------------

    @Test
    void onlyTheOwnerMayEditAClientsTermsOrStatus() {
        AuthResponse owner = registerOwner();
        UserAccount smm = member(tenantOf(owner), "СММ", AccessLevel.FULL);
        ClientDetailDto client = createClient(owner, List.of(smm), 50000);

        assertThat(exchange("/api/v1/clients/" + client.id(), HttpMethod.PUT, token(smm),
                clientPayload("Перейменований", List.of(smm.getId().toString()), 1)).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange("/api/v1/clients/" + client.id() + "/status", HttpMethod.PATCH, token(smm),
                Map.of("status", "ARCHIVED")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(exchange("/api/v1/clients/" + client.id(), HttpMethod.PUT, owner.accessToken(),
                clientPayload("Перейменований", List.of(smm.getId().toString()), 60000)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(detailFor(client.id(), owner.accessToken()).name()).isEqualTo("Перейменований");
    }

    // ---- Income: your own, or all of it -----------------------------------

    @Test
    void eachMemberSeesOnlyTheirOwnIncomeFromAClientAndTheOwnerSeesTheAgencys() {
        AuthResponse owner = registerOwner();
        UserAccount a = member(tenantOf(owner), "Оксана", AccessLevel.FULL);
        UserAccount b = member(tenantOf(owner), "Іван", AccessLevel.FULL);
        UserAccount c = member(tenantOf(owner), "Без виплат", AccessLevel.FULL);
        ClientDetailDto client = createClient(owner, List.of(a, b, c), 50000);
        payOut(owner, a, client.id(), 10000);
        payOut(owner, b, client.id(), 7000);

        ClientDetailDto forOwner = detailFor(client.id(), owner.accessToken());
        assertThat(forOwner.revenueScope()).isEqualTo(com.frilanceos.backend.clients.dto.RevenueScope.AGENCY);
        assertThat(forOwner.monthlyRevenue()).isEqualByComparingTo("50000");

        ClientDetailDto forA = detailFor(client.id(), token(a));
        assertThat(forA.revenueScope()).isEqualTo(com.frilanceos.backend.clients.dto.RevenueScope.PERSONAL);
        assertThat(forA.monthlyRevenue()).isEqualByComparingTo("10000");
        assertThat(detailFor(client.id(), token(b)).monthlyRevenue()).isEqualByComparingTo("7000");
        // No payouts: no figure at all — not a ₴0 that reads as fact.
        assertThat(detailFor(client.id(), token(c)).monthlyRevenue()).isNull();

        ClientListItemDto[] list = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(token(a))), ClientListItemDto[].class).getBody();
        assertThat(list[0].monthlyRevenue()).isEqualByComparingTo("10000");
        // The agency's fee and the other member's pay are nowhere in what A received.
        assertThat(restTemplate.exchange(url("/api/v1/clients/" + client.id()), HttpMethod.GET,
                new HttpEntity<>(bearer(token(a))), String.class).getBody()).doesNotContain("50000", "7000");
    }

    // ---- Notes -------------------------------------------------------------

    @Test
    void notesAreSharedWithWhoeverSeesTheClientAndOnlyTheirAuthorOrTheOwnerChangeThem() {
        AuthResponse owner = registerOwner();
        UserAccount a = member(tenantOf(owner), "Оксана", AccessLevel.FULL);
        UserAccount b = member(tenantOf(owner), "Іван", AccessLevel.FULL);
        UserAccount outsider = member(tenantOf(owner), "Не призначена", AccessLevel.FULL);
        ClientDetailDto client = createClient(owner, List.of(a, b), null);
        String notes = "/api/v1/clients/" + client.id() + "/notes";

        ClientNoteDto note = restTemplate.exchange(url(notes), HttpMethod.POST,
                new HttpEntity<>(Map.of("body", "  Клієнт любить мінімалізм  "), bearer(token(a))),
                ClientNoteDto.class).getBody();
        assertThat(note.body()).isEqualTo("Клієнт любить мінімалізм");
        assertThat(note.authorName()).isEqualTo("Оксана");

        ClientNoteDto[] seenByB = restTemplate.exchange(url(notes), HttpMethod.GET,
                new HttpEntity<>(bearer(token(b))), ClientNoteDto[].class).getBody();
        assertThat(seenByB).hasSize(1);
        assertThat(seenByB[0].canModify()).isFalse();

        assertThat(exchange(notes + "/" + note.id(), HttpMethod.PUT, token(b), Map.of("body", "хак"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(notes + "/" + note.id(), HttpMethod.DELETE, token(b), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        // A member not staffed on the client cannot even tell it exists.
        assertThat(exchange(notes, HttpMethod.GET, token(outsider), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(exchange(notes + "/" + note.id(), HttpMethod.PUT, token(a), Map.of("body", "Оновлено"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange(notes + "/" + note.id(), HttpMethod.DELETE, owner.accessToken(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void namedLinksSitBesideTheFilesAndOnlyWebAddressesAreTaken() {
        AuthResponse owner = registerOwner();
        UserAccount a = member(tenantOf(owner), "Оксана", AccessLevel.FULL);
        UserAccount b = member(tenantOf(owner), "Іван", AccessLevel.FULL);
        ClientDetailDto client = createClient(owner, List.of(a, b), null);
        String links = "/api/v1/clients/" + client.id() + "/links";

        ClientAttachmentsResponse.ClientLinkDto brief = restTemplate.exchange(url(links), HttpMethod.POST,
                new HttpEntity<>(Map.of("title", " Бриф ", "url", "https://docs.google.com/document/d/abc/edit"),
                        bearer(token(a))), ClientAttachmentsResponse.ClientLinkDto.class).getBody();
        assertThat(brief.title()).isEqualTo("Бриф");
        assertThat(brief.url()).isEqualTo("https://docs.google.com/document/d/abc/edit");
        assertThat(brief.addedByName()).isEqualTo("Оксана");

        // No title: the site's name; no scheme: https.
        ClientAttachmentsResponse.ClientLinkDto photos = restTemplate.exchange(url(links), HttpMethod.POST,
                new HttpEntity<>(Map.of("url", "www.canva.com/design/xyz"), bearer(token(a))),
                ClientAttachmentsResponse.ClientLinkDto.class).getBody();
        assertThat(photos.title()).isEqualTo("canva.com");
        assertThat(photos.url()).isEqualTo("https://www.canva.com/design/xyz");

        for (String bad : List.of("javascript:alert(1)", "file:///etc/passwd", "ftp://x.com/a", "not a link",
                "https://user:pass@example.com/")) {
            assertThat(exchange(links, HttpMethod.POST, token(a), Map.of("title", "x", "url", bad)).getStatusCode())
                    .as(bad).isEqualTo(HttpStatus.BAD_REQUEST);
        }

        ClientAttachmentsResponse.ClientLinkDto[] seenByB = restTemplate.exchange(url(links), HttpMethod.GET,
                new HttpEntity<>(bearer(token(b))), ClientAttachmentsResponse.ClientLinkDto[].class).getBody();
        assertThat(seenByB).hasSize(2);
        assertThat(seenByB[0].canDelete()).isFalse();
        assertThat(exchange(links + "/" + brief.id(), HttpMethod.DELETE, token(b), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(links + "/" + brief.id(), HttpMethod.DELETE, owner.accessToken(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void anotherAgencyCannotReadOrWriteThisClientsNotesOrFiles() {
        AuthResponse owner = registerOwner();
        AuthResponse rival = registerOwner();
        ClientDetailDto client = createClient(owner, List.of(), null);

        assertThat(exchange("/api/v1/clients/" + client.id() + "/notes", HttpMethod.GET, rival.accessToken(), null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange("/api/v1/clients/" + client.id() + "/files", HttpMethod.GET, rival.accessToken(), null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(upload(client.id(), rival.accessToken(), "x.pdf", new byte[] {1}).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ---- Files -------------------------------------------------------------

    @Test
    void aFileRoundTripsAsAnAttachmentAndOnlyItsUploaderOrTheOwnerDeletesIt() {
        AuthResponse owner = registerOwner();
        UserAccount a = member(tenantOf(owner), "Оксана", AccessLevel.FULL);
        UserAccount b = member(tenantOf(owner), "Іван", AccessLevel.FULL);
        ClientDetailDto client = createClient(owner, List.of(a, b), null);
        byte[] bytes = "%PDF-1.4 test".getBytes();

        // The directory part of the name is the uploader's, and must go.
        ClientFileDto file = upload(client.id(), token(a), "../../брифінг.pdf", bytes).getBody();
        assertThat(file.name()).isEqualTo("брифінг.pdf");
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.uploadedByName()).isEqualTo("Оксана");

        ResponseEntity<byte[]> download = restTemplate.exchange(
                url("/api/v1/clients/" + client.id() + "/files/" + file.id() + "/download"), HttpMethod.GET,
                new HttpEntity<>(bearer(token(b))), byte[].class);
        assertThat(download.getBody()).isEqualTo(bytes);
        assertThat(download.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment");
        assertThat(download.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");

        String deletePath = "/api/v1/clients/" + client.id() + "/files/" + file.id();
        assertThat(exchange(deletePath, HttpMethod.DELETE, token(b), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(exchange(deletePath, HttpMethod.DELETE, owner.accessToken(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        // Gone from the database, so the download is a 404 — not a file that is still served.
        assertThat(exchange(deletePath + "/download", HttpMethod.GET, token(a), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void scriptableOrExecutableFilesAndEmptyFilesAreRefused() {
        AuthResponse owner = registerOwner();
        ClientDetailDto client = createClient(owner, List.of(), null);

        for (String bad : List.of("page.html", "image.svg", "run.exe", "noextension")) {
            ResponseEntity<ClientFileDto> response = upload(client.id(), owner.accessToken(), bad, new byte[] {1});
            assertThat(response.getStatusCode()).as(bad).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(upload(client.id(), owner.accessToken(), "empty.pdf", new byte[0]).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void readOnlyAccessCanReadButNotAddNotesOrFiles() {
        AuthResponse owner = registerOwner();
        UserAccount reader = member(tenantOf(owner), "Читач", AccessLevel.READ);
        ClientDetailDto client = createClient(owner, List.of(reader), null);

        assertThat(exchange("/api/v1/clients/" + client.id() + "/notes", HttpMethod.GET, token(reader), null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exchange("/api/v1/clients/" + client.id() + "/notes", HttpMethod.POST, token(reader),
                Map.of("body", "x")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(upload(client.id(), token(reader), "a.pdf", new byte[] {1}).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
