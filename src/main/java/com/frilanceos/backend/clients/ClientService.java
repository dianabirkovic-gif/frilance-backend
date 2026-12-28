package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.dto.ClientResponse.ActivityEntryDto;
import com.frilanceos.backend.clients.dto.ClientResponse.AssigneeDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientDetailDto;
import com.frilanceos.backend.clients.dto.ClientResponse.ClientListItemDto;
import com.frilanceos.backend.clients.dto.CreateClientRequest;
import com.frilanceos.backend.clients.dto.RevenueScope;
import com.frilanceos.backend.clients.dto.UpdateClientAssigneesRequest;
import com.frilanceos.backend.clients.dto.UpdateClientRequest;
import com.frilanceos.backend.clients.dto.UpdateClientStatusRequest;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.Post;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.finance.FinanceEntry;
import com.frilanceos.backend.finance.FinanceEntryRepository;
import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.ledger.EventLogEntry;
import com.frilanceos.backend.ledger.EventLogEntryRepository;
import java.time.DayOfWeek;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * FR-05: client list/card. Every query is scoped to
 * {@code TenantContext.currentTenantId()} — see this repo's CLAUDE.md
 * "Tenant isolation" section before adding a query here that doesn't filter
 * by owner id.
 *
 * <p>Two independent access checks apply here and it matters that they stay
 * separate: {@link AccessService} decides whether the member may open the
 * Clients section at all and whether they may write in it (the owner's
 * per-member grant), while {@link ClientVisibility} decides <em>which</em>
 * clients they see once inside — FR-05's rule that an SMM sees only clients
 * assigned to them, shared with the content plan so the two screens can't
 * disagree about it.
 */
@Service
public class ClientService {

    private static final Map<DayOfWeek, String> WEEKDAY_LABELS = Map.of(
            DayOfWeek.MONDAY, "Пн",
            DayOfWeek.TUESDAY, "Вт",
            DayOfWeek.WEDNESDAY, "Ср",
            DayOfWeek.THURSDAY, "Чт",
            DayOfWeek.FRIDAY, "Пт",
            DayOfWeek.SATURDAY, "Сб",
            DayOfWeek.SUNDAY, "Нд");

    private final ClientRepository clientRepository;
    private final ClientAssigneeRepository clientAssigneeRepository;
    private final UserAccountRepository userAccountRepository;
    private final PostRepository postRepository;
    private final EventLogEntryRepository eventLogEntryRepository;
    private final AccessService accessService;
    private final ClientVisibility clientVisibility;
    private final FinanceEntryRepository financeEntryRepository;

    public ClientService(ClientRepository clientRepository, ClientAssigneeRepository clientAssigneeRepository,
                          UserAccountRepository userAccountRepository,
                          PostRepository postRepository, EventLogEntryRepository eventLogEntryRepository,
                          AccessService accessService, ClientVisibility clientVisibility,
                          FinanceEntryRepository financeEntryRepository) {
        this.financeEntryRepository = financeEntryRepository;
        this.clientRepository = clientRepository;
        this.clientAssigneeRepository = clientAssigneeRepository;
        this.userAccountRepository = userAccountRepository;
        this.postRepository = postRepository;
        this.eventLogEntryRepository = eventLogEntryRepository;
        this.accessService = accessService;
        this.clientVisibility = clientVisibility;
    }

    @Transactional(readOnly = true)
    public List<ClientListItemDto> listClients(SecurityUser currentUser) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        LocalDate today = LocalDate.now();

        Revenue revenue = revenueFor(currentUser, today);
        return clientVisibility.visibleClients(currentUser).stream()
                .map(client -> toListItem(client, today, revenue))
                .toList();
    }

    /**
     * The roster the assignee picker offers: everyone in this tenant, by name
     * and role only.
     *
     * <p>This is the narrow members lookup {@code new-requirements.md} #16
     * said to build before anything could assign people — {@code GET /team} is
     * owner-only (#11), so a PM with Clients FULL had no way to populate a
     * picker. Deliberately narrower than that roster: no email, no access
     * matrix, no invite state. Guarded on Clients <em>edit</em>, because the
     * names of members already staffed on a client come embedded in the client
     * itself; this list is only needed in order to change the staffing.
     */
    @Transactional(readOnly = true)
    public List<AssigneeDto> listAssignableMembers(SecurityUser currentUser) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        UUID tenantId = TenantContext.currentTenantId();

        // The tenant owner is a member of their own agency and does run
        // accounts personally on a small team, so they are in the list too.
        Stream<UserAccount> owner = userAccountRepository.findById(tenantId).stream();
        return Stream.concat(owner, userAccountRepository.findByAgencyOwnerId(tenantId).stream())
                .filter(account -> account.getStatus() != UserStatus.DEACTIVATED
                        && account.getStatus() != UserStatus.DELETED)
                .filter(distinctById())
                .sorted(Comparator.comparing(UserAccount::getFullName))
                .map(this::toAssigneeDto)
                .toList();
    }

    /** The owner can also appear in {@code findByAgencyOwnerId} for a solo tenant. */
    private static Predicate<UserAccount> distinctById() {
        Set<UUID> seen = new HashSet<>();
        return account -> seen.add(account.getId());
    }

    @Transactional(readOnly = true)
    public ClientDetailDto getClient(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        return toDetail(client, LocalDate.now(), revenueFor(currentUser, LocalDate.now()));
    }

    @Transactional
    public ClientDetailDto createClient(SecurityUser currentUser, CreateClientRequest request) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        UUID tenantId = TenantContext.currentTenantId();
        List<UserAccount> assignees = resolveAssigneesInTenant(request.assigneeIds(), tenantId);
        Client client = new Client(
                tenantId, request.name(), request.niche(), request.status(),
                request.tariffPlan(), request.cooperationStartDate(), request.serviceCost(),
                request.contactName(), request.contactRole(), request.contactPhone(), request.contactEmail(),
                request.stage() != null ? request.stage() : ClientStage.INTRO);
        clientRepository.save(client);
        replaceAssignees(client, assignees);
        return toDetail(client, LocalDate.now(), revenueFor(currentUser, LocalDate.now()));
    }

    @Transactional
    public ClientDetailDto updateClient(SecurityUser currentUser, UUID clientId, UpdateClientRequest request) {
        requireOwnsTenant(currentUser);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        List<UserAccount> assignees =
                resolveAssigneesInTenant(request.assigneeIds(), TenantContext.currentTenantId());
        client.update(
                request.name(), request.niche(), request.status(), request.tariffPlan(),
                request.cooperationStartDate(), request.serviceCost(), request.contactName(),
                request.contactRole(), request.contactPhone(), request.contactEmail(), request.stage());
        replaceAssignees(client, assignees);
        return toDetail(client, LocalDate.now(), revenueFor(currentUser, LocalDate.now()));
    }

    @Transactional
    public ClientDetailDto updateClientStatus(SecurityUser currentUser, UUID clientId,
                                               UpdateClientStatusRequest request) {
        requireOwnsTenant(currentUser);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        client.updateStatus(request.status());
        return toDetail(client, LocalDate.now(), revenueFor(currentUser, LocalDate.now()));
    }

    /**
     * Restaff a client without touching anything else about it — the members
     * a client carries change far more often than its tariff or its contact.
     *
     * <p>Guarded on the Clients edit grant, like every other write here: the
     * owner is not the only one who may staff an account (see
     * {@code new-requirements.md} #22). Note this lets a member remove
     * themselves from a client they can see, after which they cannot see it;
     * that is a consequence of staffing being the visibility rule, not an
     * oversight.
     */
    @Transactional
    public ClientDetailDto updateClientAssignees(SecurityUser currentUser, UUID clientId,
                                                  UpdateClientAssigneesRequest request) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        replaceAssignees(client, resolveAssigneesInTenant(request.assigneeIds(), client.getOwnerId()));
        return toDetail(client, LocalDate.now(), revenueFor(currentUser, LocalDate.now()));
    }

    /**
     * Whose money the revenue figures show. The owner (and a freelancer, who is
     * their own tenant) sees what each client is worth to the agency — the
     * service cost. A team member sees only what they themselves were paid for
     * that client this month: the settled payouts addressed to them and filed
     * against it. Nobody else's pay, and not the agency's fee, ever reaches them.
     *
     * <p>Computed once per request and handed down, so a list of forty clients
     * is one finance query, not forty.
     */
    private Revenue revenueFor(SecurityUser currentUser, LocalDate today) {
        if (RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            return Revenue.agency();
        }
        YearMonth month = YearMonth.from(today);
        Map<UUID, BigDecimal> perClient = new HashMap<>();
        financeEntryRepository
                .findByOwnerIdAndRecipientUserIdAndTypeAndEntryDateBetween(
                        TenantContext.currentTenantId(), currentUser.getUserId(), FinanceEntryType.PAYOUT,
                        month.atDay(1), month.atEndOfMonth())
                .stream()
                .filter(FinanceEntry::isSettled)
                .filter(entry -> entry.getClientId() != null)
                .forEach(entry -> perClient.merge(entry.getClientId(), entry.getAmount(), BigDecimal::add));
        return Revenue.personal(perClient);
    }

    private record Revenue(RevenueScope scope, Map<UUID, BigDecimal> personal) {
        static Revenue agency() {
            return new Revenue(RevenueScope.AGENCY, Map.of());
        }

        static Revenue personal(Map<UUID, BigDecimal> perClient) {
            return new Revenue(RevenueScope.PERSONAL, perClient);
        }

        /** Null is "no figure" — rendered as a dash, never as a ₴0 that reads as fact. */
        BigDecimal forClient(Client client) {
            return scope == RevenueScope.AGENCY ? client.getServiceCost() : personal.get(client.getId());
        }
    }

    private void requireOwnsTenant(SecurityUser currentUser) {
        // Editing what a client *is* — its terms, its contact, its status — is the
        // agency owner's. The Clients grant still decides who may open the section
        // and who may add notes, files and staffing.
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the agency owner can edit a client");
        }
    }

    private ClientListItemDto toListItem(Client client, LocalDate today, Revenue revenue) {
        return new ClientListItemDto(
                client.getId().toString(),
                client.getName(),
                client.getNiche(),
                assigneesOf(client),
                client.getStatus().name(),
                nextPostLabel(client, today),
                revenue.forClient(client),
                revenue.scope(),
                lastActivityLabel(client),
                ClientArchiveCleanup.deletesOn(client),
                client.getArchiveClearedAt() != null);
    }

    private ClientDetailDto toDetail(Client client, LocalDate today, Revenue revenue) {
        List<ActivityEntryDto> activity = eventLogEntryRepository
                .findByOwnerIdAndClientIdOrderByOccurredAtDesc(client.getOwnerId(), client.getId(), PageRequest.of(0, 10))
                .stream()
                .map(entry -> new ActivityEntryDto(
                        RelativeTimeFormatter.format(entry.getOccurredAt(), Instant.now()),
                        entry.getActorInitials(),
                        entry.getActorName(),
                        entry.getDescription()))
                .toList();

        boolean ownerView = revenue.scope() == RevenueScope.AGENCY;
        return new ClientDetailDto(
                client.getId().toString(),
                client.getName(),
                client.getNiche(),
                assigneesOf(client),
                client.getStatus().name(),
                revenue.forClient(client),
                revenue.scope(),
                CooperationDurationFormatter.format(client.getCooperationStartDate(), client.getStatus(), today),
                client.getContactName(),
                client.getContactRole(),
                client.getContactPhone(),
                client.getContactEmail(),
                client.getStage().name(),
                activity,
                ownerView ? client.getTariffPlan() : null,
                ownerView ? client.getCooperationStartDate() : null,
                ownerView ? client.getServiceCost() : null,
                ClientArchiveCleanup.deletesOn(client),
                client.getArchiveClearedAt() != null);
    }

    /**
     * Every assignee has to be an account in this tenant, checked on write.
     * Two things go wrong otherwise: the names are read back by id with no
     * tenant filter, so an id from another agency would surface that person's
     * real name in this tenant's client list; and — since V13 made the
     * assignee set the row-scoping rule — an id from outside the tenant is a
     * staffing slot that grants nobody anything, on a client that members
     * scoped by {@code allClients} can no longer reach.
     *
     * <p>An empty set is legitimate: an unstaffed client, visible to the owner
     * and to anyone with {@code allClients}, and to nobody else.
     */
    private List<UserAccount> resolveAssigneesInTenant(List<UUID> assigneeIds, UUID tenantId) {
        if (assigneeIds == null || assigneeIds.isEmpty()) {
            return List.of();
        }
        // Distinct, because the unique constraint would reject a repeated id
        // with a 500 rather than the 400 the caller deserves.
        return assigneeIds.stream().distinct()
                .map(id -> userAccountRepository.findById(id)
                        .filter(account -> account.tenantId().equals(tenantId))
                        .filter(account -> account.getStatus() != UserStatus.DEACTIVATED
                        && account.getStatus() != UserStatus.DELETED)
                        .orElseThrow(() -> ApiException.badRequest("Assignee is not a member of this team")))
                .toList();
    }

    /**
     * Staffing is written as a whole set — delete every row for the client,
     * then insert the new one. A client carries a handful of members, so
     * diffing would be more code than it saves, and the replace is inside the
     * caller's transaction either way.
     */
    private void replaceAssignees(Client client, List<UserAccount> assignees) {
        clientAssigneeRepository.deleteByOwnerIdAndClientId(client.getOwnerId(), client.getId());
        // Flush the deletes before the inserts: without it Hibernate may order
        // an insert before the delete of the row it collides with and trip the
        // (client_id, user_id) unique constraint on an unchanged assignee.
        clientAssigneeRepository.flush();
        clientAssigneeRepository.saveAll(assignees.stream()
                .map(account -> new ClientAssignee(client.getOwnerId(), client.getId(), account.getId()))
                .toList());
    }

    /** The members staffed on a client, named for the UI. */
    private List<AssigneeDto> assigneesOf(Client client) {
        return clientAssigneeRepository.findByOwnerIdAndClientId(client.getOwnerId(), client.getId()).stream()
                .map(link -> userAccountRepository.findById(link.getUserId()).orElse(null))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(UserAccount::getFullName))
                .map(this::toAssigneeDto)
                .toList();
    }

    private AssigneeDto toAssigneeDto(UserAccount account) {
        return new AssigneeDto(
                account.getId().toString(),
                account.getFullName(),
                initials(account.getFullName()),
                account.getRole().name());
    }

    private String nextPostLabel(Client client, LocalDate today) {
        Optional<Post> nextPost = postRepository
                .findFirstByOwnerIdAndClientIdAndScheduledDateGreaterThanEqualOrderByScheduledDateAsc(
                        client.getOwnerId(), client.getId(), today);
        return nextPost
                .map(post -> WEEKDAY_LABELS.getOrDefault(post.getScheduledDate().getDayOfWeek(), "")
                        + ", " + post.getTitle())
                .orElse("Не заплановано");
    }

    private String lastActivityLabel(Client client) {
        List<EventLogEntry> latest = eventLogEntryRepository
                .findByOwnerIdAndClientIdOrderByOccurredAtDesc(client.getOwnerId(), client.getId(), PageRequest.of(0, 1));
        if (latest.isEmpty()) {
            return "—";
        }
        return RelativeTimeFormatter.format(latest.get(0).getOccurredAt(), Instant.now());
    }

    private String initials(String fullName) {
        String[] parts = fullName.trim().split("\\s+");
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (!part.isEmpty()) {
                result.append(Character.toUpperCase(part.charAt(0)));
            }
            if (result.length() >= 2) {
                break;
            }
        }
        return result.toString();
    }
}
