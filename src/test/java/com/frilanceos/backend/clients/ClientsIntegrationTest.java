package com.frilanceos.backend.clients;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.MemberAccess;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.clients.dto.ClientResponse.AssigneeDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientDetailDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientListItemDto;
import com.frilanceos.backend.common.security.JwtService;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Exercises FR-05's list endpoint against a real Postgres container: tenant
 * isolation (NFR-04) and the "SMM sees only their own clients" RBAC rule.
 * Requires a local Docker daemon; see this repo's README if none is
 * available.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ClientsIntegrationTest {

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
    private ClientRepository clientRepository;

    @Autowired
    private ClientAssigneeRepository clientAssigneeRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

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

    @Test
    void ownerSeesOnlyTheirOwnTenantsClients() {
        AuthResponse ownerA = registerAgencyOwner();
        UUID ownerAId = jwtService.parse(ownerA.accessToken()).userId();
        clientRepository.save(new Client(ownerAId, "Клієнт A", "Ніша", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.INTRO));

        AuthResponse ownerB = registerAgencyOwner();

        ResponseEntity<ClientListItemDto[]> responseA = restTemplate.exchange(
                url("/api/v1/clients"), HttpMethod.GET, new HttpEntity<>(bearer(ownerA.accessToken())),
                ClientListItemDto[].class);
        ResponseEntity<ClientListItemDto[]> responseB = restTemplate.exchange(
                url("/api/v1/clients"), HttpMethod.GET, new HttpEntity<>(bearer(ownerB.accessToken())),
                ClientListItemDto[].class);

        assertThat(responseA.getBody()).extracting(ClientListItemDto::name).contains("Клієнт A");
        // Tenant isolation (NFR-04): owner B must never see owner A's client.
        assertThat(responseB.getBody()).isEmpty();
    }

    @Test
    void smmSeesOnlyClientsAssignedToThem() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = jwtService.parse(owner.accessToken()).userId();

        UserAccount smm = new UserAccount("smm-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Тестова СММ", Role.SMM, WorkMode.AGENCY, ownerId);
        userAccountRepository.save(smm);
        String smmToken = jwtService.issueAccessToken(smm);

        Client staffed = clientRepository.save(new Client(ownerId, "Клієнт СММ", "Ніша", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.INTRO));
        clientAssigneeRepository.save(new ClientAssignee(ownerId, staffed.getId(), smm.getId()));
        clientRepository.save(new Client(ownerId, "Клієнт іншого", "Ніша", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.INTRO));

        ResponseEntity<ClientListItemDto[]> response = restTemplate.exchange(
                url("/api/v1/clients"), HttpMethod.GET, new HttpEntity<>(bearer(smmToken)),
                ClientListItemDto[].class);

        assertThat(response.getBody()).hasSize(1);
        assertThat(response.getBody()[0].name()).isEqualTo("Клієнт СММ");
    }

    /**
     * The assignee id arrives from the client and was stored unchecked, while
     * {@code resolveAssignee} reads the account back by id with no tenant
     * filter — so an id belonging to another agency came back as that
     * person's real name in this tenant's client list. It also produced a row
     * no scoped member could ever open again, since visibility is "assigned
     * to me".
     */
    @Test
    void aClientCannotBeAssignedToSomeoneOutsideTheTenant() {
        AuthResponse ownerA = registerAgencyOwner();
        AuthResponse ownerB = registerAgencyOwner();
        UUID ownerBId = jwtService.parse(ownerB.accessToken()).userId();

        UserAccount smmOfB = new UserAccount("smm-of-b-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Чужа СММ", Role.SMM, WorkMode.AGENCY, ownerBId);
        userAccountRepository.save(smmOfB);

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "name", "Клієнт A",
                        "status", "ACTIVE",
                        "assigneeIds", List.of(smmOfB.getId().toString()),
                        "contactName", "Ігор Петренко",
                        "contactPhone", "+380501234567",
                        "contactEmail", "igor@example.com"), bearer(ownerA.accessToken())),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).doesNotContain("Чужа СММ");
    }

    @Test
    void unauthenticatedRequestIsRejected() {
        ResponseEntity<String> response = restTemplate.getForEntity(url("/api/v1/clients"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void severalMembersCanBeStaffedOnOneClientAndEachOfThemSeesIt() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        UserAccount first = saveMember(ownerId, "Перша СММ", Role.SMM);
        UserAccount second = saveMember(ownerId, "Друга СММ", Role.SMM);

        ClientDetailDto created = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Спільний клієнт",
                        List.of(first.getId().toString(), second.getId().toString())),
                        bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();

        assertThat(created.assignees()).extracting(AssigneeDto::name)
                .containsExactly("Друга СММ", "Перша СММ");

        // FR-05 row scoping: staffing is what grants sight of the client.
        for (UserAccount member : List.of(first, second)) {
            ClientListItemDto[] visible = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                    new HttpEntity<>(bearer(jwtService.issueAccessToken(member))), ClientListItemDto[].class)
                    .getBody();
            assertThat(visible).extracting(ClientListItemDto::name).containsExactly("Спільний клієнт");
        }
    }

    @Test
    void removingAMemberFromAClientTakesTheirSightOfItAway() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        UserAccount member = saveMember(ownerId, "Тимчасова СММ", Role.SMM);
        String memberToken = jwtService.issueAccessToken(member);

        ClientDetailDto created = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Клієнт", List.of(member.getId().toString())),
                        bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();

        assertThat(restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(memberToken)), ClientListItemDto[].class).getBody()).hasSize(1);

        // Same payload, empty staffing.
        restTemplate.exchange(url("/api/v1/clients/" + created.id()), HttpMethod.PUT,
                new HttpEntity<>(newClientPayload("Клієнт", List.of()), bearer(owner.accessToken())),
                ClientDetailDto.class);

        assertThat(restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(memberToken)), ClientListItemDto[].class).getBody()).isEmpty();
    }

    @Test
    void anAssigneeFromAnotherTenantIsRejected() {
        AuthResponse owner = registerAgencyOwner();
        AuthResponse stranger = registerAgencyOwner();

        // The body is otherwise valid, so a 400 can only come from the
        // assignee check — an incomplete body would be rejected by Bean
        // Validation first and this would assert nothing.
        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Клієнт", List.of(tenantOf(stranger).toString())),
                        bearer(owner.accessToken())),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("Assignee is not a member of this team");

        // And the same body with a member of this tenant goes through, so the
        // rejection is about the assignee and not about the payload.
        assertThat(restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Клієнт", List.of()), bearer(owner.accessToken())),
                String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void theAssignablePickerListsTheTenantAndNobodyElse() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        saveMember(ownerId, "Наша СММ", Role.SMM);
        AuthResponse other = registerAgencyOwner();
        saveMember(tenantOf(other), "Чужа СММ", Role.SMM);

        AssigneeDto[] members = restTemplate.exchange(url("/api/v1/clients/assignable-members"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), AssigneeDto[].class).getBody();

        assertThat(members).extracting(AssigneeDto::name)
                .contains("Наша СММ")
                .doesNotContain("Чужа СММ");
        // The owner runs accounts personally on a small team, so they are in it.
        assertThat(members).extracting(AssigneeDto::id).contains(ownerId.toString());
    }

    @Test
    void restaffingAClientDoesNotDisturbTheRestOfIt() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        UserAccount first = saveMember(ownerId, "Перша", Role.SMM);
        UserAccount second = saveMember(ownerId, "Друга", Role.SMM);

        ClientDetailDto created = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Клієнт", List.of(first.getId().toString())),
                        bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();

        ClientDetailDto restaffed = restTemplate.exchange(
                url("/api/v1/clients/" + created.id() + "/assignees"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("assigneeIds", List.of(second.getId().toString())),
                        bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();

        assertThat(restaffed.assignees()).extracting(AssigneeDto::name).containsExactly("Друга");
        // The narrow endpoint exists so a caller cannot blank fields it never
        // sees — the detail DTO carries no tariffPlan to send back.
        assertThat(restaffed.name()).isEqualTo("Клієнт");
        assertThat(restaffed.niche()).isEqualTo("Ніша");
        assertThat(restaffed.contactName()).isEqualTo("Ігор Петренко");
    }

    @Test
    void restaffingIsRefusedWithoutAClientsEditGrant() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = tenantOf(owner);
        // An SMM gets Clients = FULL by default; the refusal under test is for a
        // member whose Clients grant the owner has lowered to READ.
        UserAccount member = saveMember(ownerId, "Читач", Role.SMM);
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        levels.put(AppSection.CLIENTS, AccessLevel.READ);
        member.replaceAccess(new MemberAccess(levels));
        userAccountRepository.save(member);

        ClientDetailDto created = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(newClientPayload("Клієнт", List.of(member.getId().toString())),
                        bearer(owner.accessToken())),
                ClientDetailDto.class).getBody();

        ResponseEntity<String> response = restTemplate.exchange(
                url("/api/v1/clients/" + created.id() + "/assignees"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("assigneeIds", List.of()), bearer(jwtService.issueAccessToken(member))),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /**
     * A valid create-client body. Every required field is here on purpose:
     * omitting one makes Bean Validation answer 400 before the service runs,
     * which silently turns an assignee-rejection test into a test of
     * `@NotBlank`.
     */
    private Map<String, Object> newClientPayload(String name, List<String> assigneeIds) {
        return Map.of(
                "name", name,
                "niche", "Ніша",
                "status", "ACTIVE",
                "contactName", "Ігор Петренко",
                "contactPhone", "+380501234567",
                "contactEmail", "igor@example.com",
                // Required by PUT (@NotNull); POST ignores it and starts at INTRO.
                "stage", "INTRO",
                "assigneeIds", assigneeIds);
    }

    private UUID tenantOf(AuthResponse auth) {
        return jwtService.parse(auth.accessToken()).userId();
    }

    private UserAccount saveMember(UUID ownerId, String fullName, Role role) {
        return userAccountRepository.save(new UserAccount("m-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), fullName, role, WorkMode.AGENCY, ownerId));
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
