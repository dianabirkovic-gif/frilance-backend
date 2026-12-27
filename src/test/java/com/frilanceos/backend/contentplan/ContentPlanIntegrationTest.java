package com.frilanceos.backend.contentplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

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
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientAssignee;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStage;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.common.security.JwtService;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.ContentPlanDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostDto;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * FR-08 against a real Postgres container: tenant isolation (NFR-04), the
 * "SMM sees only their own clients' posts" acceptance criterion, and the
 * per-member Content grant. Requires a local Docker daemon; see this repo's
 * README if none is available.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ContentPlanIntegrationTest {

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

    /**
     * TestRestTemplate's default {@code HttpURLConnection}-backed factory
     * cannot issue PATCH at all, and the status/rating endpoints are PATCH —
     * same swap TeamIntegrationTest makes, at no extra dependency.
     */
    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private ClientAssigneeRepository clientAssigneeRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private AuthResponse registerAgencyOwner() {
        RegisterRequest register = new RegisterRequest(
                "owner-" + UUID.randomUUID() + "@example.com", "password123", "Тестова Власниця", WorkMode.AGENCY);
        return restTemplate.postForObject(url("/api/v1/auth/register"), register, AuthResponse.class);
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    @Autowired
    private com.frilanceos.backend.clients.ClientArchiveCleanup archiveCleanup;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private UUID tenantOf(AuthResponse auth) {
        return jwtService.parse(auth.accessToken()).userId();
    }

    /** `assigneeId` staffs the client through the join table — FR-05's row scoping since V13. */
    private Client saveClient(UUID ownerId, String name, UUID assigneeId) {
        return saveClient(ownerId, name, assigneeId, ClientStatus.ACTIVE);
    }

    private Client saveClient(UUID ownerId, String name, UUID assigneeId, ClientStatus status) {
        Client client = clientRepository.save(new Client(ownerId, name, "Ніша", status,
                null, null, null, null, null, null, null, ClientStage.INTRO));
        if (assigneeId != null) {
            clientAssigneeRepository.save(new ClientAssignee(ownerId, client.getId(), assigneeId));
        }
        return client;
    }

    private Post savePost(Client client, String title, LocalDate date, PostStatus status) {
        // No author: these stand in for rows written before authorship existed.
        return postRepository.save(new Post(client.getOwnerId(), client.getId(), client.getName(),
                PostType.REELS, title, date, status, null, null));
    }

    /** A member of {@code ownerId}'s tenant with one Content grant and everything else NONE. */
    private String memberToken(UUID ownerId, Role role, AccessLevel contentLevel) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, AccessLevel.NONE);
        }
        levels.put(AppSection.CONTENT, contentLevel);

        UserAccount member = new UserAccount("member-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Тестова Учасниця", role, WorkMode.AGENCY, ownerId,
                UserStatus.ACTIVE, null, new MemberAccess(levels));
        userAccountRepository.save(member);
        return jwtService.issueAccessToken(member);
    }

    private ResponseEntity<ContentPlanDto> getPlan(String token, String query) {
        return restTemplate.exchange(url("/api/v1/content-plan" + query), HttpMethod.GET,
                new HttpEntity<>(bearer(token)), ContentPlanDto.class);
    }

    private LocalDate dayThisMonth(int day) {
        return YearMonth.now().atDay(day);
    }

    @Test
    void ownerSeesOnlyTheirOwnTenantsPosts() {
        AuthResponse ownerA = registerAgencyOwner();
        AuthResponse ownerB = registerAgencyOwner();
        Client clientOfA = saveClient(tenantOf(ownerA), "Клієнт A", null);
        savePost(clientOfA, "Пост A", dayThisMonth(10), PostStatus.DRAFT);

        ContentPlanDto planA = getPlan(ownerA.accessToken(), "").getBody();
        ContentPlanDto planB = getPlan(ownerB.accessToken(), "").getBody();

        assertThat(planA.posts()).extracting(PostDto::title).containsExactly("Пост A");
        // Tenant isolation (NFR-04): owner B must never see owner A's plan.
        assertThat(planB.posts()).isEmpty();
        assertThat(planB.clients()).isEmpty();
    }

    /**
     * FR-08 acceptance: "SMM бачить у контент-плані лише публікації
     * прикріплених до нього клієнтів." The Content grant opens the section;
     * it does not widen whose posts are in it.
     */
    @Test
    void smmSeesOnlyPostsOfClientsAssignedToThem() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        String smmToken = memberToken(ownerId, Role.SMM, AccessLevel.FULL);
        UUID smmId = jwtService.parse(smmToken).userId();

        Client mine = saveClient(ownerId, "Мій клієнт", smmId);
        Client someoneElses = saveClient(ownerId, "Чужий клієнт", null);
        savePost(mine, "Мій пост", dayThisMonth(5), PostStatus.DRAFT);
        savePost(someoneElses, "Чужий пост", dayThisMonth(6), PostStatus.DRAFT);

        ContentPlanDto plan = getPlan(smmToken, "").getBody();

        assertThat(plan.posts()).extracting(PostDto::title).containsExactly("Мій пост");
        assertThat(plan.clients()).extracting(client -> client.name()).containsExactly("Мій клієнт");
        assertThat(plan.totalPosts()).isEqualTo(1);
    }

    @Test
    void aPostOfAnotherMembersClientCannotBeReadOrChanged() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        String smmToken = memberToken(ownerId, Role.SMM, AccessLevel.FULL);

        Client someoneElses = saveClient(ownerId, "Чужий клієнт", null);
        Post post = savePost(someoneElses, "Чужий пост", dayThisMonth(7), PostStatus.DRAFT);

        ResponseEntity<String> statusChange = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + post.getId() + "/status"), HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "PUBLISHED"), bearer(smmToken)), String.class);
        ResponseEntity<String> deletion = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + post.getId()), HttpMethod.DELETE,
                new HttpEntity<>(bearer(smmToken)), String.class);

        // 404, not 403 — a 403 would confirm the post exists.
        assertThat(statusChange.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(deletion.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(postRepository.findById(post.getId())).isPresent();
    }

    @Test
    void aMemberWithoutTheContentGrantCannotOpenThePlan() {
        AuthResponse owner = registerAgencyOwner();
        String noAccessToken = memberToken(tenantOf(owner), Role.SMM, AccessLevel.NONE);

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/content-plan"), HttpMethod.GET,
                new HttpEntity<>(bearer(noAccessToken)), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void readAccessOpensThePlanButRejectsWrites() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        String readToken = memberToken(ownerId, Role.PROJECT_MANAGER, AccessLevel.READ);
        Client client = saveClient(ownerId, "Клієнт", null);

        assertThat(getPlan(readToken, "").getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> creation = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "REELS",
                        "title", "Не має зберегтись",
                        "scheduledDate", dayThisMonth(12).toString()), bearer(readToken)),
                String.class);

        assertThat(creation.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void createdPostRecordsWhoWroteIt() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);

        PostDto created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "REELS",
                        "title", "Reels про догляд",
                        "scheduledDate", dayThisMonth(12).toString()), bearer(owner.accessToken())),
                PostDto.class).getBody();

        assertThat(created.authorId()).isEqualTo(tenantOf(owner).toString());
        assertThat(created.authorName()).isEqualTo("Тестова Власниця");

        // And it survives the round trip, not just the create response.
        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();
        assertThat(plan.posts()).filteredOn(p -> p.title().equals("Reels про догляд"))
                .singleElement()
                .satisfies(p -> assertThat(p.authorName()).isEqualTo("Тестова Власниця"));
    }

    @Test
    void authorIsTheMemberWhoCreatedThePostNotTheTenantOwner() {
        AuthResponse owner = registerAgencyOwner();
        String member = memberToken(tenantOf(owner), Role.SMM, AccessLevel.FULL);
        // An SMM is row-scoped (FR-08): they can only post for a client they are staffed on.
        Client client = saveClient(tenantOf(owner), "Клієнт", jwtService.parse(member).userId());

        PostDto created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "POST",
                        "title", "Пост від SMM",
                        "scheduledDate", dayThisMonth(14).toString()), bearer(member)),
                PostDto.class).getBody();

        assertThat(created.authorName()).isEqualTo("Тестова Учасниця");
        assertThat(created.authorId()).isNotEqualTo(tenantOf(owner).toString());
    }

    @Test
    void editingAPostLeavesItsAuthorAlone() {
        AuthResponse owner = registerAgencyOwner();
        String member = memberToken(tenantOf(owner), Role.SMM, AccessLevel.FULL);
        // An SMM is row-scoped (FR-08): they can only post for a client they are staffed on.
        Client client = saveClient(tenantOf(owner), "Клієнт", jwtService.parse(member).userId());

        PostDto created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "POST",
                        "title", "Чернетка",
                        "scheduledDate", dayThisMonth(14).toString()), bearer(member)),
                PostDto.class).getBody();

        // The owner edits somebody else's post: authorship must not transfer.
        PostDto edited = restTemplate.exchange(url("/api/v1/content-plan/posts/" + created.id()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "POST",
                        "title", "Відредаговано власницею",
                        "scheduledDate", dayThisMonth(14).toString(),
                        "status", "REVIEW"), bearer(owner.accessToken())),
                PostDto.class).getBody();

        assertThat(edited.title()).isEqualTo("Відредаговано власницею");
        assertThat(edited.authorId()).isEqualTo(created.authorId());
        assertThat(edited.authorName()).isEqualTo("Тестова Учасниця");
    }

    @Test
    void aPostWrittenBeforeAuthorshipExistedSimplyHasNone() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);
        savePost(client, "Старий пост", dayThisMonth(9), PostStatus.DRAFT);

        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();

        assertThat(plan.posts()).filteredOn(p -> p.title().equals("Старий пост"))
                .singleElement()
                .satisfies(p -> {
                    assertThat(p.authorId()).isNull();
                    assertThat(p.authorName()).isNull();
                });
    }

    @Test
    void createdPostDefaultsToDraftAndLandsInItsMonth() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);

        ResponseEntity<PostDto> created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "CAROUSEL",
                        "title", "Кейс клієнта",
                        "scheduledDate", dayThisMonth(15).toString()), bearer(owner.accessToken())),
                PostDto.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().status()).isEqualTo("DRAFT");
        assertThat(created.getBody().clientName()).isEqualTo("Клієнт");
        assertThat(created.getBody().rating()).isNull();

        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();
        assertThat(plan.posts()).extracting(PostDto::title).contains("Кейс клієнта");

        ContentPlanDto nextMonth = getPlan(owner.accessToken(), "?month=" + YearMonth.now().plusMonths(1)).getBody();
        assertThat(nextMonth.posts()).isEmpty();
    }

    /** Diana, Dec 27: an archived client loses its posts 30 days later, after a warning 7 days before. */
    @Test
    void anArchivedClientsPostsGoAfterThirtyDaysAndTheClientStays() {
        AuthResponse owner = registerAgencyOwner();
        Client gone = saveClient(tenantOf(owner), "Пішов", null, ClientStatus.ARCHIVED);
        Client working = saveClient(tenantOf(owner), "Працює", null, ClientStatus.ACTIVE);
        savePost(gone, "Старий пост", dayThisMonth(3), PostStatus.PUBLISHED);
        savePost(working, "Живий пост", dayThisMonth(3), PostStatus.PUBLISHED);
        assertThat(clientRepository.findById(gone.getId()).orElseThrow().getArchivedAt()).isNotNull();
        assertThat(clientRepository.findById(working.getId()).orElseThrow().getArchivedAt()).isNull();

        java.time.Instant now = java.time.Instant.now();
        jdbc.update("UPDATE client SET archived_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(java.time.Duration.ofDays(24))), gone.getId());
        assertThat(archiveCleanup.takeDueForWarning(now)).extracting(d -> d.clientName()).containsExactly("Пішов");
        assertThat(archiveCleanup.takeDueForWarning(now)).isEmpty();
        assertThat(archiveCleanup.clearExpired(now)).isZero();

        jdbc.update("UPDATE client SET archived_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(java.time.Duration.ofDays(31))), gone.getId());
        assertThat(archiveCleanup.clearExpired(now)).isEqualTo(1);

        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();
        assertThat(plan.posts()).extracting(PostDto::title).containsExactly("Живий пост");
        Client after = clientRepository.findById(gone.getId()).orElseThrow();
        assertThat(after.getArchiveClearedAt()).isNotNull();
        assertThat(after.getName()).isEqualTo("Пішов");
        assertThat(archiveCleanup.clearExpired(now)).isZero();
    }

    @Test
    void bringingAClientBackFromTheArchiveStopsTheClock() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Повернувся", null, ClientStatus.ARCHIVED);
        savePost(client, "Пост", dayThisMonth(3), PostStatus.PUBLISHED);
        java.time.Instant now = java.time.Instant.now();
        jdbc.update("UPDATE client SET archived_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(java.time.Duration.ofDays(31))), client.getId());

        Client loaded = clientRepository.findById(client.getId()).orElseThrow();
        loaded.updateStatus(ClientStatus.ACTIVE);
        clientRepository.save(loaded);

        assertThat(archiveCleanup.clearExpired(now)).isZero();
        assertThat(getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody().posts()).hasSize(1);
    }

    @Test
    void dragAndDropMovesOnlyTheDate() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);
        Post post = savePost(client, "Reels про послугу", dayThisMonth(8), PostStatus.REVIEW);
        String moveUrl = url("/api/v1/content-plan/posts/" + post.getId() + "/date");

        ResponseEntity<PostDto> moved = restTemplate.exchange(moveUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("scheduledDate", dayThisMonth(12).toString()), bearer(owner.accessToken())),
                PostDto.class);
        assertThat(moved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(moved.getBody().scheduledDate()).isEqualTo(dayThisMonth(12));
        assertThat(moved.getBody().status()).isEqualTo("REVIEW");
        assertThat(moved.getBody().title()).isEqualTo("Reels про послугу");

        ResponseEntity<String> noDate = restTemplate.exchange(moveUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of(), bearer(owner.accessToken())), String.class);
        assertThat(noDate.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void onlyAPublishedPostCanBeRatedAndUnpublishingClearsTheRating() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);
        Post post = savePost(client, "Reels про послугу", dayThisMonth(8), PostStatus.DRAFT);
        String ratingUrl = url("/api/v1/content-plan/posts/" + post.getId() + "/rating");
        String statusUrl = url("/api/v1/content-plan/posts/" + post.getId() + "/status");

        ResponseEntity<String> tooEarly = restTemplate.exchange(ratingUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("rating", 3), bearer(owner.accessToken())), String.class);
        assertThat(tooEarly.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        restTemplate.exchange(statusUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "PUBLISHED"), bearer(owner.accessToken())), PostDto.class);
        ResponseEntity<PostDto> rated = restTemplate.exchange(ratingUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("rating", 3), bearer(owner.accessToken())), PostDto.class);
        assertThat(rated.getBody().rating()).isEqualTo(3);

        // Back in progress: the rating described a published post, so it goes with it.
        ResponseEntity<PostDto> reopened = restTemplate.exchange(statusUrl, HttpMethod.PATCH,
                new HttpEntity<>(Map.of("status", "REVIEW"), bearer(owner.accessToken())), PostDto.class);
        assertThat(reopened.getBody().rating()).isNull();
    }

    @Test
    void aPostCannotBeMovedToAClientTheMemberCannotSee() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        String smmToken = memberToken(ownerId, Role.SMM, AccessLevel.FULL);
        UUID smmId = jwtService.parse(smmToken).userId();

        Client mine = saveClient(ownerId, "Мій клієнт", smmId);
        Client someoneElses = saveClient(ownerId, "Чужий клієнт", null);
        Post post = savePost(mine, "Мій пост", dayThisMonth(9), PostStatus.DRAFT);

        ResponseEntity<String> response = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + post.getId()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", someoneElses.getId().toString(),
                        "type", "POST",
                        "title", "Мій пост",
                        "scheduledDate", dayThisMonth(9).toString(),
                        "status", "DRAFT"), bearer(smmToken)),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(postRepository.findById(post.getId()).orElseThrow().getClientId()).isEqualTo(mine.getId());
    }

    /**
     * Requirement #23: a completed («Завершено» — {@link ClientStatus#ARCHIVED})
     * client takes no new posts. The refusal is a property of the client, so
     * the tenant owner is refused on the same terms as a member with Content
     * FULL — there is no override to assert an exception for.
     */
    @Test
    void aPostCannotBePlannedForACompletedClient() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        String smmToken = memberToken(ownerId, Role.SMM, AccessLevel.FULL);
        UUID smmId = jwtService.parse(smmToken).userId();
        Client completed = saveClient(ownerId, "Завершений клієнт", smmId, ClientStatus.ARCHIVED);

        Map<String, String> body = Map.of(
                "clientId", completed.getId().toString(),
                "type", "REELS",
                "title", "Не має зберегтись",
                "scheduledDate", dayThisMonth(11).toString());

        ResponseEntity<String> byMember = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(body, bearer(smmToken)), String.class);
        ResponseEntity<String> byOwner = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(body, bearer(owner.accessToken())), String.class);

        assertThat(byMember.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(byOwner.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(postRepository.findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                ownerId, Set.of(completed.getId()), YearMonth.now().atDay(1), YearMonth.now().atEndOfMonth()))
                .isEmpty();
    }

    /**
     * The other half of #23: only creation is blocked. The completed client
     * stays in the picker — flagged, because that is what the create form
     * reads to close the option off — and the plan it already has stays
     * writable.
     */
    @Test
    void aCompletedClientStaysInThePlanAndItsExistingPostsStayEditable() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        saveClient(ownerId, "Активний клієнт", null);
        Client completed = saveClient(ownerId, "Завершений клієнт", null, ClientStatus.ARCHIVED);
        Post existing = savePost(completed, "Останній пост", dayThisMonth(4), PostStatus.DRAFT);

        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();

        assertThat(plan.clients()).extracting(client -> client.name(), client -> client.archived())
                .containsExactlyInAnyOrder(
                        tuple("Активний клієнт", false),
                        tuple("Завершений клієнт", true));
        assertThat(plan.posts()).extracting(PostDto::title).contains("Останній пост");

        ResponseEntity<PostDto> edited = restTemplate.exchange(
                url("/api/v1/content-plan/posts/" + existing.getId()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", completed.getId().toString(),
                        "type", "POST",
                        "title", "Останній пост, відредаговано",
                        "scheduledDate", dayThisMonth(4).toString(),
                        "status", "PUBLISHED"), bearer(owner.accessToken())),
                PostDto.class);

        assertThat(edited.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(edited.getBody().title()).isEqualTo("Останній пост, відредаговано");
    }

    /**
     * #24: the note is written with the post and edited afterwards through the
     * same full-replacement PUT as every other field — which also means an
     * update that omits it clears it.
     */
    @Test
    void aPostsNoteIsWrittenEditedAndCleared() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);
        String note = "<p><strong>Бриф</strong> від клієнтки 🔥</p><ul><li>без знижок</li></ul>";

        PostDto created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "REELS",
                        "title", "Reels про догляд",
                        "scheduledDate", dayThisMonth(12).toString(),
                        "note", note), bearer(owner.accessToken())),
                PostDto.class).getBody();

        // The emoji is stored as a character reference (see PostNoteSanitizerTest);
        // the formatting is kept as written.
        assertThat(created.note()).contains("<strong>Бриф</strong>").contains("<li>без знижок</li>")
                .contains("&#x1f525;");

        // It comes back on the plan, not just in the create response.
        ContentPlanDto plan = getPlan(owner.accessToken(), "?month=" + YearMonth.now()).getBody();
        assertThat(plan.posts()).filteredOn(post -> post.id().equals(created.id()))
                .singleElement()
                .satisfies(post -> assertThat(post.note()).isEqualTo(created.note()));

        PostDto edited = restTemplate.exchange(url("/api/v1/content-plan/posts/" + created.id()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "REELS",
                        "title", "Reels про догляд",
                        "scheduledDate", dayThisMonth(12).toString(),
                        "status", "REVIEW",
                        "note", "<p>Переписали</p>"), bearer(owner.accessToken())),
                PostDto.class).getBody();
        assertThat(edited.note()).isEqualTo("<p>Переписали</p>");

        // No note in the request body at all: a full replacement without one
        // is a post without one.
        PostDto cleared = restTemplate.exchange(url("/api/v1/content-plan/posts/" + created.id()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "REELS",
                        "title", "Reels про догляд",
                        "scheduledDate", dayThisMonth(12).toString(),
                        "status", "REVIEW"), bearer(owner.accessToken())),
                PostDto.class).getBody();
        assertThat(cleared.note()).isNull();
    }

    /**
     * The editor cannot produce a script tag, but the endpoint does not talk to
     * the editor — it talks to whatever holds a token. Sanitizing is the
     * server's job and this is the test that says so; the empty-editor markup
     * in the same payload must also come back as no note rather than as
     * "&lt;p&gt;&lt;/p&gt;".
     */
    @Test
    void noteMarkupIsSanitizedOnTheServerNotTrustedFromTheClient() {
        AuthResponse owner = registerAgencyOwner();
        Client client = saveClient(tenantOf(owner), "Клієнт", null);

        PostDto created = restTemplate.exchange(url("/api/v1/content-plan/posts"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "POST",
                        "title", "Пост",
                        "scheduledDate", dayThisMonth(13).toString(),
                        "note", "<p onclick=\"steal()\">Бриф</p><script>alert('xss')</script>"),
                        bearer(owner.accessToken())),
                PostDto.class).getBody();

        assertThat(created.note()).isEqualTo("<p>Бриф</p>");
        assertThat(postRepository.findById(UUID.fromString(created.id())).orElseThrow().getNote())
                .isEqualTo("<p>Бриф</p>");

        PostDto emptied = restTemplate.exchange(url("/api/v1/content-plan/posts/" + created.id()), HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "clientId", client.getId().toString(),
                        "type", "POST",
                        "title", "Пост",
                        "scheduledDate", dayThisMonth(13).toString(),
                        "status", "DRAFT",
                        "note", "<p></p>"), bearer(owner.accessToken())),
                PostDto.class).getBody();

        assertThat(emptied.note()).isNull();
    }

    @Test
    void anUnparseableMonthIsRejected() {
        AuthResponse owner = registerAgencyOwner();

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/content-plan?month=серпень"),
                HttpMethod.GET, new HttpEntity<>(bearer(owner.accessToken())), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
