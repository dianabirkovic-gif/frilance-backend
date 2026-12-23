package com.frilanceos.backend.team;

import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.dto.CreateClientRequest;
import com.frilanceos.backend.team.dto.DeactivateMemberRequest;
import com.frilanceos.backend.team.dto.DeactivateMemberResponse;
import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.auth.AccessLevel;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.auth.WorkMode;
import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.ClaimInviteRequest;
import com.frilanceos.backend.auth.dto.CurrentUserResponse;
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.security.JwtService;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import com.frilanceos.backend.team.dto.TeamMemberResponse;
import com.frilanceos.backend.team.dto.UpdateMemberAccessRequest;
import java.util.EnumMap;
import java.util.Map;
import java.util.List;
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
 * Requirements #6-8 and #10 (freelance-all/new-requirements.md): invite/claim
 * flow, owner-only RBAC on inviting/revoking/regranting, tenant isolation,
 * the invite-token fix (claiming requires the one-time token from the invite
 * response, not just the email — see AuthService#claimInvite's Javadoc for
 * why email alone isn't a secret), and per-member section access. Requires a
 * local Docker daemon; see this repo's README if none is available.
 */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TeamIntegrationTest {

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
     * TestRestTemplate defaults to an {@code HttpURLConnection}-backed factory,
     * which cannot issue PATCH at all and aborts on a 401 that carries a body
     * ("cannot retry due to server authentication, in streaming mode"). This
     * test needs both — {@code PATCH /team/{id}/access} and asserting the 401
     * from a rejected login. The JDK HttpClient factory handles them and costs
     * no extra dependency.
     */
    @BeforeEach
    void useJdkHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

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

    /** Every section at one level, so a test only has to name the sections it actually cares about. */
    private Map<AppSection, AccessLevel> access(AccessLevel base, Object... sectionLevelPairs) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, base);
        }
        for (int i = 0; i < sectionLevelPairs.length; i += 2) {
            levels.put((AppSection) sectionLevelPairs[i], (AccessLevel) sectionLevelPairs[i + 1]);
        }
        return levels;
    }

    @Test
    void ownerCanInviteAndInvitedMemberCanClaimWithTheRightTokenAndLogIn() {
        AuthResponse owner = registerAgencyOwner();
        String email = "pm-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> inviteResponse = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Тестовий ПМ", email, Role.PROJECT_MANAGER,
                        access(AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);

        assertThat(inviteResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(inviteResponse.getBody().member().status()).isEqualTo(UserStatus.INVITED);
        String token = inviteResponse.getBody().inviteToken();
        assertThat(token).isNotBlank();

        // Can't log in before claiming — same generic message as any wrong password (no status leak).
        ResponseEntity<String> loginBeforeClaim = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest(email, "whatever123"), String.class);
        assertThat(loginBeforeClaim.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(loginBeforeClaim.getBody()).contains("Invalid email or password");

        // Knowing only the email (e.g. from GET /api/v1/team, visible to any teammate) is not enough to claim it.
        ResponseEntity<String> claimWithoutToken = restTemplate.postForEntity(
                url("/api/v1/auth/claim-invite"), new ClaimInviteRequest(email, "wrong-token", "attackerpass1"),
                String.class);
        assertThat(claimWithoutToken.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // The code pasted from a chat with a space and a line break around it still works.
        ResponseEntity<AuthResponse> claimResponse = restTemplate.postForEntity(
                url("/api/v1/auth/claim-invite"), new ClaimInviteRequest(email, " " + token + "\n", "realpassword1"),
                AuthResponse.class);
        assertThat(claimResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(claimResponse.getBody().role()).isEqualTo(Role.PROJECT_MANAGER);

        // Claiming again (even with the right token) is rejected — same generic message as any bad claim.
        ResponseEntity<String> secondClaim = restTemplate.postForEntity(
                url("/api/v1/auth/claim-invite"), new ClaimInviteRequest(email, token, "anotherpassword"),
                String.class);
        assertThat(secondClaim.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Now logs in normally with the password they set.
        ResponseEntity<AuthResponse> loginAfterClaim = restTemplate.postForEntity(
                url("/api/v1/auth/login"), new LoginRequest(email, "realpassword1"), AuthResponse.class);
        assertThat(loginAfterClaim.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void nonOwnerCannotInviteTeamMembers() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = jwtService.parse(owner.accessToken()).userId();

        UserAccount smm = new UserAccount("smm-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Тестова СММ", Role.SMM, WorkMode.AGENCY, ownerId);
        userAccountRepository.save(smm);
        String smmToken = jwtService.issueAccessToken(smm);

        ResponseEntity<String> response = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Хтось", "someone-" + UUID.randomUUID() + "@example.com",
                        Role.SMM, access(AccessLevel.FULL)), bearer(smmToken)),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void teamRosterIsIsolatedPerTenant() {
        AuthResponse ownerA = registerAgencyOwner();
        restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасник А", "member-a-" + UUID.randomUUID()
                        + "@example.com", Role.SMM, access(AccessLevel.FULL)), bearer(ownerA.accessToken())),
                InviteTeamMemberResponse.class);

        AuthResponse ownerB = registerAgencyOwner();

        ResponseEntity<TeamMemberResponse[]> rosterB = restTemplate.exchange(
                url("/api/v1/team"), HttpMethod.GET, new HttpEntity<>(bearer(ownerB.accessToken())),
                TeamMemberResponse[].class);

        // Tenant isolation (NFR-04): owner B must never see owner A's invited members.
        assertThat(rosterB.getBody()).isEmpty();
    }

    @Test
    void ownerCanRevokeAndReinviteAfterAHijackOrMistake() {
        AuthResponse owner = registerAgencyOwner();
        String email = "revoke-me-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Помилковий Запис", email, Role.SMM, access(AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        UUID memberId = invite.getBody().member().id();

        // Re-inviting the same email while the old account still exists correctly 409s.
        ResponseEntity<String> duplicateInvite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Дубль", email, Role.SMM, access(AccessLevel.FULL)), bearer(owner.accessToken())),
                String.class);
        assertThat(duplicateInvite.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Void> revoke = restTemplate.exchange(
                url("/api/v1/team/" + memberId), HttpMethod.DELETE, new HttpEntity<>(bearer(owner.accessToken())),
                Void.class);
        assertThat(revoke.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // The email is free again, so re-inviting it now succeeds with a fresh token.
        ResponseEntity<InviteTeamMemberResponse> reinvite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Новий Запис", email, Role.SMM, access(AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        assertThat(reinvite.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(reinvite.getBody().inviteToken()).isNotEqualTo(invite.getBody().inviteToken());
    }

    @Test
    void nonOwnerCannotRevokeAndOwnerCannotRevokeAnotherTenantsMember() {
        AuthResponse ownerA = registerAgencyOwner();
        UUID ownerAId = jwtService.parse(ownerA.accessToken()).userId();
        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасник А", "member-" + UUID.randomUUID()
                        + "@example.com", Role.SMM, access(AccessLevel.FULL)), bearer(ownerA.accessToken())),
                InviteTeamMemberResponse.class);
        UUID memberId = invite.getBody().member().id();

        UserAccount pmOfA = new UserAccount("pm-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "ПМ Агенції А", Role.PROJECT_MANAGER, WorkMode.AGENCY,
                ownerAId);
        userAccountRepository.save(pmOfA);
        String pmToken = jwtService.issueAccessToken(pmOfA);

        ResponseEntity<String> pmRevokeAttempt = restTemplate.exchange(
                url("/api/v1/team/" + memberId), HttpMethod.DELETE, new HttpEntity<>(bearer(pmToken)), String.class);
        assertThat(pmRevokeAttempt.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        AuthResponse ownerB = registerAgencyOwner();
        ResponseEntity<String> crossTenantRevokeAttempt = restTemplate.exchange(
                url("/api/v1/team/" + memberId), HttpMethod.DELETE, new HttpEntity<>(bearer(ownerB.accessToken())),
                String.class);
        assertThat(crossTenantRevokeAttempt.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void grantedAccessSupersedesTheRoleAndReadOnlySectionsRejectWrites() {
        AuthResponse owner = registerAgencyOwner();
        String email = "smm-access-" + UUID.randomUUID() + "@example.com";

        // An SMM whose role would historically have meant "no finance, no everything":
        // the owner's grant is now the whole answer, so finance is theirs and clients
        // is read-only.
        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Обмежена СММ", email, Role.SMM,
                        access(AccessLevel.NONE, AppSection.CLIENTS, AccessLevel.READ,
                                AppSection.FINANCE, AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        assertThat(invite.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(invite.getBody().member().access())
                .containsEntry(AppSection.CLIENTS, AccessLevel.READ)
                .containsEntry(AppSection.CONTENT, AccessLevel.NONE)
                .containsEntry(AppSection.FINANCE, AccessLevel.FULL);

        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);
        assertThat(member.access()).containsEntry(AppSection.CLIENTS, AccessLevel.READ);

        // READ opens the section...
        ResponseEntity<String> listClients = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), String.class);
        assertThat(listClients.getStatusCode()).isEqualTo(HttpStatus.OK);

        // ...but not its writes. The payload has to be a *valid* one (requirement
        // #3's mandatory contact fields included) or @Valid rejects it with a 400
        // before the access check ever runs, and the test would pass for the
        // wrong reason.
        ResponseEntity<String> createClient = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "name", "Новий клієнт",
                        "status", "ACTIVE",
                        "contactName", "Ігор Петренко",
                        "contactPhone", "+380501234567",
                        "contactEmail", "igor@example.com"), bearer(member.accessToken())),
                String.class);
        assertThat(createClient.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void aSectionGrantedNoneIsNotReachableAtAll() {
        AuthResponse owner = registerAgencyOwner();
        String email = "no-clients-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Без Клієнтів", email, Role.PROJECT_MANAGER,
                        access(AccessLevel.NONE)), bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);

        ResponseEntity<String> listClients = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), String.class);
        assertThat(listClients.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void ownerCanChangeAccessAfterwardsAndItAppliesToTheMembersExistingSession() {
        AuthResponse owner = registerAgencyOwner();
        String email = "regrant-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасниця", email, Role.SMM, access(AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        UUID memberId = invite.getBody().member().id();
        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);

        ResponseEntity<TeamMemberResponse> updated = restTemplate.exchange(
                url("/api/v1/team/" + memberId + "/access"), HttpMethod.PATCH,
                new HttpEntity<>(new UpdateMemberAccessRequest(access(AccessLevel.NONE)), bearer(owner.accessToken())),
                TeamMemberResponse.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().access()).containsEntry(AppSection.CLIENTS, AccessLevel.NONE);

        // The member's token predates the change and is still valid — grants are read
        // from the database per request precisely so this closes immediately.
        ResponseEntity<String> listClients = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), String.class);
        assertThat(listClients.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // And they can see the new matrix without logging in again.
        ResponseEntity<CurrentUserResponse> me = restTemplate.exchange(url("/api/v1/auth/me"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), CurrentUserResponse.class);
        assertThat(me.getBody().access()).containsEntry(AppSection.CLIENTS, AccessLevel.NONE);
    }

    @Test
    void onlyTheOwnerOfTheSameTenantCanChangeAccess() {
        AuthResponse ownerA = registerAgencyOwner();
        UUID ownerAId = jwtService.parse(ownerA.accessToken()).userId();
        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасник А",
                        "member-" + UUID.randomUUID() + "@example.com", Role.SMM, access(AccessLevel.READ)),
                        bearer(ownerA.accessToken())),
                InviteTeamMemberResponse.class);
        UUID memberId = invite.getBody().member().id();

        UserAccount pmOfA = new UserAccount("pm-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "ПМ Агенції А", Role.PROJECT_MANAGER, WorkMode.AGENCY,
                ownerAId);
        userAccountRepository.save(pmOfA);

        ResponseEntity<String> pmAttempt = restTemplate.exchange(url("/api/v1/team/" + memberId + "/access"),
                HttpMethod.PATCH,
                new HttpEntity<>(new UpdateMemberAccessRequest(access(AccessLevel.FULL)),
                        bearer(jwtService.issueAccessToken(pmOfA))),
                String.class);
        assertThat(pmAttempt.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        AuthResponse ownerB = registerAgencyOwner();
        ResponseEntity<String> crossTenantAttempt = restTemplate.exchange(
                url("/api/v1/team/" + memberId + "/access"), HttpMethod.PATCH,
                new HttpEntity<>(new UpdateMemberAccessRequest(access(AccessLevel.FULL)),
                        bearer(ownerB.accessToken())),
                String.class);
        assertThat(crossTenantAttempt.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anIncompleteAccessMatrixIsRejectedRatherThanSilentlyGrantingNone() {
        AuthResponse owner = registerAgencyOwner();
        Map<AppSection, AccessLevel> partial = Map.of(AppSection.CLIENTS, AccessLevel.FULL);

        ResponseEntity<String> response = restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Неповний Доступ",
                        "partial-" + UUID.randomUUID() + "@example.com", Role.SMM, partial),
                        bearer(owner.accessToken())),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /**
     * The roster carries every member's email, their claim status and their
     * whole access matrix — which is the shopping list for deciding what to
     * attack and whose invite is still unclaimed. Owner-only, not
     * any-authenticated-member.
     */
    @Test
    void theRosterIsOwnerOnly() {
        AuthResponse owner = registerAgencyOwner();
        String email = "roster-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Учасниця", email, Role.PROJECT_MANAGER,
                        access(AccessLevel.FULL)), bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        AuthResponse member = restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);

        // FULL on every section, and it still doesn't reach the roster: team
        // management isn't a grantable section.
        ResponseEntity<String> asMember = restTemplate.exchange(url("/api/v1/team"), HttpMethod.GET,
                new HttpEntity<>(bearer(member.accessToken())), String.class);
        assertThat(asMember.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> asOwner = restTemplate.exchange(url("/api/v1/team"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), String.class);
        assertThat(asOwner.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /**
     * Revoking deletes the account, so a token issued before the revoke would
     * otherwise keep working for the rest of its 24h life — which is exactly
     * the window revoke exists to close.
     */
    @Test
    void aRevokedOwnersTokenStopsWorkingImmediately() {
        AuthResponse ownerA = registerAgencyOwner();
        UUID ownerAId = jwtService.parse(ownerA.accessToken()).userId();

        userAccountRepository.deleteById(ownerAId);

        ResponseEntity<String> afterDeletion = restTemplate.exchange(url("/api/v1/team"), HttpMethod.GET,
                new HttpEntity<>(bearer(ownerA.accessToken())), String.class);
        // The token is turned away before it reaches the team module at all.
        assertThat(afterDeletion.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** Requirement #9 scopes revoke to pending invites; the UI only offers it there. */
    @Test
    void onlyAPendingInviteCanBeRevoked() {
        AuthResponse owner = registerAgencyOwner();
        String email = "revoke-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Ще Не Активна", email, Role.SMM,
                        access(AccessLevel.READ)), bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        UUID memberId = invite.getBody().member().id();

        restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);

        ResponseEntity<String> revokeActive = restTemplate.exchange(url("/api/v1/team/" + memberId),
                HttpMethod.DELETE, new HttpEntity<>(bearer(owner.accessToken())), String.class);
        assertThat(revokeActive.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(userAccountRepository.findById(memberId)).isPresent();

        String pendingEmail = "pending-" + UUID.randomUUID() + "@example.com";
        ResponseEntity<InviteTeamMemberResponse> pending = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Ще Запрошена", pendingEmail, Role.SMM,
                        access(AccessLevel.READ)), bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);
        UUID pendingId = pending.getBody().member().id();

        ResponseEntity<String> revokePending = restTemplate.exchange(url("/api/v1/team/" + pendingId),
                HttpMethod.DELETE, new HttpEntity<>(bearer(owner.accessToken())), String.class);
        assertThat(revokePending.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(userAccountRepository.findById(pendingId)).isEmpty();
    }

    /** Invites a member and claims it, so they are ACTIVE with a known password. Returns their id. */
    private UUID activeMember(AuthResponse owner, String email, String fullName, Role role) {
        InviteTeamMemberResponse invite = restTemplate.exchange(url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest(fullName, email, role, access(AccessLevel.FULL)),
                        bearer(owner.accessToken())), InviteTeamMemberResponse.class).getBody();
        restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.inviteToken(), "memberpass1"), AuthResponse.class);
        return invite.member().id();
    }

    /**
     * «Виключити працівника»: the person can't sign in and their old token dies at once, their
     * clients go to whoever the owner names, and their work stays. The owner can give access back.
     */
    @Test
    void ownerRemovesAMemberHandsTheirClientsOverAndCanGiveAccessBack() {
        AuthResponse owner = registerAgencyOwner();
        String leavingEmail = "leaving-" + UUID.randomUUID() + "@example.com";
        UUID leavingId = activeMember(owner, leavingEmail, "Лера", Role.SMM);
        UUID stayingId = activeMember(owner, "staying-" + UUID.randomUUID() + "@example.com", "Аліна", Role.SMM);
        String leavingToken = restTemplate.postForObject(url("/api/v1/auth/login"),
                new LoginRequest(leavingEmail, "memberpass1"), AuthResponse.class).accessToken();

        CreateClientRequest client = new CreateClientRequest("Кав’ярня Зерно", null, null, null,
                List.of(leavingId), null, ClientStatus.ACTIVE, "Олена", null, "+380000000000",
                "client-" + UUID.randomUUID() + "@example.com", null);
        ResponseEntity<String> created = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.POST,
                new HttpEntity<>(client, bearer(owner.accessToken())), String.class);
        assertThat(created.getStatusCode().is2xxSuccessful()).isTrue();

        // Nobody but the owner removes people.
        ResponseEntity<String> byMember = restTemplate.exchange(url("/api/v1/team/" + stayingId + "/deactivate"),
                HttpMethod.POST, new HttpEntity<>(new DeactivateMemberRequest(null), bearer(leavingToken)),
                String.class);
        assertThat(byMember.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<DeactivateMemberResponse> removed = restTemplate.exchange(
                url("/api/v1/team/" + leavingId + "/deactivate"), HttpMethod.POST,
                new HttpEntity<>(new DeactivateMemberRequest(stayingId), bearer(owner.accessToken())),
                DeactivateMemberResponse.class);
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(removed.getBody().member().status()).isEqualTo(UserStatus.DEACTIVATED);
        assertThat(removed.getBody().clientCount()).isEqualTo(1);
        assertThat(removed.getBody().replacementName()).isEqualTo("Аліна");

        // The token issued before stops working on its very next request, and a new sign-in is refused.
        ResponseEntity<String> oldToken = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(leavingToken)), String.class);
        assertThat(oldToken.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<String> login = restTemplate.postForEntity(url("/api/v1/auth/login"),
                new LoginRequest(leavingEmail, "memberpass1"), String.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(login.getBody()).contains("ACCOUNT_DEACTIVATED");

        // The client is now Аліна's, Лера is off it, and she is out of the picker but still on the roster.
        String clients = restTemplate.exchange(url("/api/v1/clients"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), String.class).getBody();
        assertThat(clients).contains("Кав’ярня Зерно").contains("Аліна").doesNotContain("Лера");
        String assignable = restTemplate.exchange(url("/api/v1/clients/assignable-members"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), String.class).getBody();
        assertThat(assignable).contains("Аліна").doesNotContain("Лера");
        TeamMemberResponse[] roster = restTemplate.exchange(url("/api/v1/team"), HttpMethod.GET,
                new HttpEntity<>(bearer(owner.accessToken())), TeamMemberResponse[].class).getBody();
        assertThat(roster).anySatisfy(m -> {
            assertThat(m.id()).isEqualTo(leavingId);
            assertThat(m.status()).isEqualTo(UserStatus.DEACTIVATED);
        });

        // Removing twice is a 400, not a silent no-op.
        ResponseEntity<String> again = restTemplate.exchange(url("/api/v1/team/" + leavingId + "/deactivate"),
                HttpMethod.POST, new HttpEntity<>(new DeactivateMemberRequest(null), bearer(owner.accessToken())),
                String.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Access back: same password, signs in again.
        ResponseEntity<TeamMemberResponse> back = restTemplate.exchange(
                url("/api/v1/team/" + leavingId + "/reactivate"), HttpMethod.POST,
                new HttpEntity<>(bearer(owner.accessToken())), TeamMemberResponse.class);
        assertThat(back.getBody().status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(restTemplate.postForEntity(url("/api/v1/auth/login"),
                new LoginRequest(leavingEmail, "memberpass1"), String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /**
     * The roster is built from user_account, so anything the mutations key off
     * has to be too. Keying them off the team_member join row — which only
     * {@code invite} creates — meant an account that reached the tenant any
     * other way (V4's demo seed, for one) listed in the UI behind an edit
     * button that could only ever 404.
     */
    @Test
    void accessIsEditableForAMemberWithNoTeamMemberJoinRow() {
        AuthResponse owner = registerAgencyOwner();
        UUID ownerId = jwtService.parse(owner.accessToken()).userId();

        UserAccount seeded = new UserAccount("seeded-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password123"), "Засіяна Оксана", Role.SMM, WorkMode.AGENCY, ownerId);
        userAccountRepository.save(seeded);

        ResponseEntity<TeamMemberResponse> updated = restTemplate.exchange(
                url("/api/v1/team/" + seeded.getId() + "/access"), HttpMethod.PATCH,
                new HttpEntity<>(new UpdateMemberAccessRequest(
                        access(AccessLevel.NONE, AppSection.FINANCE, AccessLevel.FULL)),
                        bearer(owner.accessToken())),
                TeamMemberResponse.class);

        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().access())
                .containsEntry(AppSection.FINANCE, AccessLevel.FULL)
                .containsEntry(AppSection.CLIENTS, AccessLevel.NONE);
    }

    /**
     * Requirement #9's promise is that unknown email, already-claimed and
     * wrong-token are indistinguishable. This pins the observable half —
     * status and message. The other half is timing, which
     * {@code AuthService#verify} handles by always doing one bcrypt
     * comparison; that isn't asserted here because a wall-clock threshold on
     * a shared CI box is a flaky test, not a proof.
     */
    @Test
    void everyClaimFailureLooksTheSameFromOutside() {
        AuthResponse owner = registerAgencyOwner();
        String email = "oracle-" + UUID.randomUUID() + "@example.com";

        ResponseEntity<InviteTeamMemberResponse> invite = restTemplate.exchange(
                url("/api/v1/team/invite"), HttpMethod.POST,
                new HttpEntity<>(new InviteTeamMemberRequest("Оракул", email, Role.SMM, access(AccessLevel.READ)),
                        bearer(owner.accessToken())),
                InviteTeamMemberResponse.class);

        ResponseEntity<String> unknownEmail = restTemplate.postForEntity(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest("nobody-" + UUID.randomUUID() + "@example.com", UUID.randomUUID().toString(),
                        "memberpass1"), String.class);
        ResponseEntity<String> wrongToken = restTemplate.postForEntity(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, UUID.randomUUID().toString(), "memberpass1"), String.class);

        restTemplate.postForObject(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), AuthResponse.class);
        ResponseEntity<String> alreadyClaimed = restTemplate.postForEntity(url("/api/v1/auth/claim-invite"),
                new ClaimInviteRequest(email, invite.getBody().inviteToken(), "memberpass1"), String.class);

        assertThat(unknownEmail.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(wrongToken.getStatusCode()).isEqualTo(unknownEmail.getStatusCode());
        assertThat(alreadyClaimed.getStatusCode()).isEqualTo(unknownEmail.getStatusCode());
        assertThat(wrongToken.getBody()).contains("Invalid or already-used invite");
        assertThat(alreadyClaimed.getBody()).contains("Invalid or already-used invite");
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
