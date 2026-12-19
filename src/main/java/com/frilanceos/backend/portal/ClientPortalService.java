package com.frilanceos.backend.portal;

import com.frilanceos.backend.clientwork.ClientWorkDtos.ClientRequestDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.NewClientRequest;
import com.frilanceos.backend.clientwork.ClientWorkService;
import com.frilanceos.backend.finance.FinanceEntry;
import com.frilanceos.backend.finance.FinanceEntryRepository;
import com.frilanceos.backend.finance.FinanceEntryType;
import com.frilanceos.backend.agency.AgencyConfig;
import com.frilanceos.backend.agency.AgencyConfigRepository;
import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.ClientDecision;
import com.frilanceos.backend.notifications.ClientDecisionEvent;
import org.springframework.context.ApplicationEventPublisher;
import com.frilanceos.backend.contentplan.Post;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.contentplan.PostStatus;
import com.frilanceos.backend.portal.PortalDtos.Decision;
import com.frilanceos.backend.portal.PortalDtos.DecisionRequest;
import com.frilanceos.backend.portal.PortalDtos.PortalCampaignDto;
import com.frilanceos.backend.portal.PortalDtos.PortalDto;
import com.frilanceos.backend.portal.PortalDtos.PortalLinkDto;
import com.frilanceos.backend.portal.PortalDtos.PortalMediaDto;
import com.frilanceos.backend.contentplan.PostMedia;
import com.frilanceos.backend.contentplan.PostMediaRepository;
import com.frilanceos.backend.contentplan.PostMediaService;
import com.frilanceos.backend.portal.PortalDtos.PortalInvoiceDto;
import com.frilanceos.backend.portal.PortalDtos.PortalPostDto;
import com.frilanceos.backend.targets.CampaignMetrics;
import com.frilanceos.backend.targets.TargetCampaign;
import com.frilanceos.backend.targets.TargetCampaignRepository;
import com.frilanceos.backend.targets.TargetCampaignResult;
import com.frilanceos.backend.targets.TargetCampaignResultRepository;
import com.frilanceos.backend.targets.TargetCampaignStat;
import com.frilanceos.backend.targets.TargetCampaignStatRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The client cabinet: a private link per client that shows them their own
 * content plan and ad results, and lets them approve a post or ask for
 * changes. No account and no password — the link is the key, so the agency
 * makes it, copies it to the client, and can replace or switch it off.
 *
 * <p>What the client sees is deliberately narrow: posts the team sent for
 * approval or later (never drafts), each with its caption but never the
 * team's note, author or rating; and campaigns with the client's own ad
 * numbers. Nothing of the agency's money, notes, team or other clients.
 */
@Service
public class ClientPortalService {

    /** What the client sees of the plan: sent for approval, ready, out. Drafts are the team's. */
    static final Set<PostStatus> VISIBLE_STATUSES = EnumSet.of(PostStatus.REVIEW, PostStatus.READY, PostStatus.PUBLISHED);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ClientPortalLinkRepository linkRepository;
    private final ClientRepository clientRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final PostRepository postRepository;
    private final TargetCampaignRepository campaignRepository;
    private final TargetCampaignStatRepository statRepository;
    private final TargetCampaignResultRepository resultRepository;
    private final AgencyConfigRepository agencyConfigRepository;
    private final UserAccountRepository userAccountRepository;
    private final PostMediaRepository postMediaRepository;
    private final PostMediaService postMediaService;
    private final FinanceEntryRepository financeEntryRepository;
    private final Clock clock;

    private final ApplicationEventPublisher events;
    private final ClientWorkService clientWorkService;

    public ClientPortalService(ClientPortalLinkRepository linkRepository, ClientRepository clientRepository,
                               ClientVisibility clientVisibility, AccessService accessService,
                               PostRepository postRepository, TargetCampaignRepository campaignRepository,
                               TargetCampaignStatRepository statRepository,
                               TargetCampaignResultRepository resultRepository,
                               AgencyConfigRepository agencyConfigRepository,
                               UserAccountRepository userAccountRepository,
                               PostMediaRepository postMediaRepository, PostMediaService postMediaService,
                               FinanceEntryRepository financeEntryRepository,
                               ApplicationEventPublisher events, ClientWorkService clientWorkService) {
        this.events = events;
        this.clientWorkService = clientWorkService;
        this.financeEntryRepository = financeEntryRepository;
        this.postMediaRepository = postMediaRepository;
        this.postMediaService = postMediaService;
        this.linkRepository = linkRepository;
        this.clientRepository = clientRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.postRepository = postRepository;
        this.campaignRepository = campaignRepository;
        this.statRepository = statRepository;
        this.resultRepository = resultRepository;
        this.agencyConfigRepository = agencyConfigRepository;
        this.userAccountRepository = userAccountRepository;
        this.clock = Clock.systemDefaultZone();
    }

    // ---- The agency's side: make, copy, replace or switch off a client's link ----

    @Transactional(readOnly = true)
    public PortalLinkDto getLink(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        return linkRepository.findByOwnerIdAndClientId(TenantContext.currentTenantId(), client.getId())
                .map(ClientPortalService::toLinkDto)
                .orElse(new PortalLinkDto(false, null, null));
    }

    /** Makes the link, or replaces it: the old address stops working at once. */
    @Transactional
    public PortalLinkDto createLink(SecurityUser currentUser, UUID clientId) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        UUID tenantId = TenantContext.currentTenantId();
        linkRepository.findByOwnerIdAndClientId(tenantId, client.getId()).ifPresent(existing -> {
            linkRepository.delete(existing);
            linkRepository.flush();
        });
        ClientPortalLink link = linkRepository.save(
                new ClientPortalLink(tenantId, client.getId(), newToken(), Instant.now(clock)));
        return toLinkDto(link);
    }

    @Transactional
    public void revokeLink(SecurityUser currentUser, UUID clientId) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        linkRepository.findByOwnerIdAndClientId(TenantContext.currentTenantId(), client.getId())
                .ifPresent(linkRepository::delete);
    }

    // ---- The client's side: no account, the token is the key ----

    @Transactional(readOnly = true)
    public PortalDto view(String token, String month) {
        ClientPortalLink link = findLinkOrThrow(token);
        Client client = findClientOrThrow(link);
        UUID tenantId = link.getOwnerId();
        YearMonth yearMonth = parseMonth(month);
        LocalDate from = yearMonth.atDay(1);
        LocalDate to = yearMonth.atEndOfMonth();

        Set<AppSection> disabled = accessService.disabledSectionsOf(tenantId);
        boolean contentEnabled = !disabled.contains(AppSection.CONTENT);
        boolean targetEnabled = !disabled.contains(AppSection.TARGET);

        List<PortalPostDto> posts = contentEnabled
                ? postRepository.findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                                tenantId, Set.of(client.getId()), from, to).stream()
                        .filter(post -> VISIBLE_STATUSES.contains(post.getStatus()))
                        .map(ClientPortalService::toPortalPost)
                        .toList()
                : List.of();

        List<PortalCampaignDto> campaigns = targetEnabled ? campaignsFor(tenantId, client, from, to) : List.of();

        boolean financeEnabled = !disabled.contains(AppSection.FINANCE);
        List<PortalInvoiceDto> invoices = financeEnabled ? invoicesFor(tenantId, client, yearMonth) : List.of();
        String paymentDetails = financeEnabled
                ? userAccountRepository.findById(tenantId).map(UserAccount::getPaymentDetails).orElse(null)
                : null;

        return new PortalDto(client.getName(), agencyNameOf(tenantId), yearMonth.toString(),
                contentEnabled, targetEnabled, posts, campaigns, financeEnabled, invoices, paymentDetails,
                clientWorkService.agreementFor(tenantId, client.getId()),
                clientWorkService.forCabinet(tenantId, client.getId()));
    }

    /** «Новий запит» from the cabinet: lands with the team as a task, with a Telegram notice. */
    @Transactional
    public ClientRequestDto createRequest(String token, NewClientRequest request) {
        ClientPortalLink link = findLinkOrThrow(token);
        Client client = findClientOrThrow(link);
        return clientWorkService.createFromCabinet(link.getOwnerId(), client, request);
    }

    /**
     * The client's invoices for the cabinet: everything still unpaid, whatever
     * month it was issued in, plus what was issued in the month being viewed.
     * Overdue first, then what is still to pay by its deadline, then paid.
     */
    private List<PortalInvoiceDto> invoicesFor(UUID tenantId, Client client, YearMonth month) {
        LocalDate today = LocalDate.now(clock);
        return financeEntryRepository.findByOwnerIdAndClientIdAndType(tenantId, client.getId(), FinanceEntryType.INCOME)
                .stream()
                .filter(entry -> !entry.isSettled() || YearMonth.from(entry.getEntryDate()).equals(month))
                .sorted(Comparator
                        .comparingInt((FinanceEntry entry) -> entry.isOverdue(today) ? 0 : entry.isSettled() ? 2 : 1)
                        .thenComparing(entry -> entry.isSettled() ? LocalDate.MIN
                                : entry.getDueDate() != null ? entry.getDueDate() : LocalDate.MAX)
                        .thenComparing(FinanceEntry::getEntryDate, Comparator.reverseOrder()))
                .map(entry -> new PortalInvoiceDto(
                        entry.getId().toString(),
                        entry.getTitle(),
                        entry.getInvoiceNumber(),
                        entry.getAmount(),
                        entry.getCurrency(),
                        entry.getEntryDate(),
                        entry.getDueDate(),
                        entry.isSettled() ? "PAID" : entry.isOverdue(today) ? "OVERDUE" : "PENDING"))
                .toList();
    }

    /**
     * The client approves a post or asks for changes. Only a post that is
     * waiting for approval can be answered; asking for changes needs a word
     * on what to change, or the team gets a refusal with nothing to act on.
     */
    @Transactional
    public PortalPostDto decide(String token, UUID postId, DecisionRequest request) {
        ClientPortalLink link = findLinkOrThrow(token);
        Client client = findClientOrThrow(link);
        if (accessService.disabledSectionsOf(link.getOwnerId()).contains(AppSection.CONTENT)) {
            throw ApiException.notFound("Post not found");
        }
        Post post = postRepository.findById(postId)
                .filter(candidate -> candidate.getOwnerId().equals(link.getOwnerId())
                        && candidate.getClientId().equals(client.getId())
                        && VISIBLE_STATUSES.contains(candidate.getStatus()))
                .orElseThrow(() -> ApiException.notFound("Post not found"));
        if (post.getStatus() != PostStatus.REVIEW) {
            throw ApiException.conflict("This post is not waiting for approval")
                    .withCode("POST_NOT_IN_REVIEW");
        }
        boolean approve = request.decision() == Decision.APPROVE;
        if (!approve && (request.comment() == null || request.comment().isBlank())) {
            throw ApiException.badRequest("Say what to change").withCode("COMMENT_REQUIRED");
        }
        post.recordClientDecision(approve ? ClientDecision.APPROVED : ClientDecision.CHANGES_REQUESTED,
                request.comment(), Instant.now(clock));
        events.publishEvent(new ClientDecisionEvent(link.getOwnerId(), client.getId(), client.getName(),
                post.getId(), post.getTitle(), post.getScheduledDate(), post.getAuthorId(), approve,
                approve ? null : request.comment()));
        return toPortalPost(post);
    }

    private List<PortalCampaignDto> campaignsFor(UUID tenantId, Client client, LocalDate from, LocalDate to) {
        List<TargetCampaign> all = campaignRepository.findByOwnerIdAndClientIdIn(tenantId, Set.of(client.getId()));
        if (all.isEmpty()) {
            return List.of();
        }
        Set<UUID> ids = all.stream().map(TargetCampaign::getId).collect(Collectors.toSet());
        Map<UUID, List<TargetCampaignStat>> stats = statRepository
                .findByOwnerIdAndCampaignIdInAndStatDateBetween(tenantId, ids, from, to).stream()
                .collect(Collectors.groupingBy(TargetCampaignStat::getCampaignId));
        Map<UUID, List<TargetCampaignResult>> results = resultRepository
                .findByOwnerIdAndCampaignIdInAndPeriodToBetween(tenantId, ids, from, to).stream()
                .collect(Collectors.groupingBy(TargetCampaignResult::getCampaignId));

        return all.stream()
                // Ran during the month, or has numbers for it.
                .filter(campaign -> stats.containsKey(campaign.getId()) || results.containsKey(campaign.getId())
                        || (!campaign.getStartDate().isAfter(to)
                        && (campaign.getEndDate() == null || !campaign.getEndDate().isBefore(from))))
                .sorted(Comparator.comparing(TargetCampaign::getStartDate).reversed()
                        .thenComparing(TargetCampaign::getName))
                .map(campaign -> new PortalCampaignDto(
                        campaign.getName(),
                        campaign.getPlatform().name(),
                        campaign.getStatus().name(),
                        campaign.getStartDate(),
                        campaign.getEndDate(),
                        CampaignMetrics.of(stats.getOrDefault(campaign.getId(), List.of()),
                                results.getOrDefault(campaign.getId(), List.of()))))
                .toList();
    }

    private ClientPortalLink findLinkOrThrow(String token) {
        if (token == null || token.length() < 20 || token.length() > 64) {
            throw ApiException.notFound("Link not found");
        }
        return linkRepository.findByToken(token).orElseThrow(() -> ApiException.notFound("Link not found"));
    }

    private Client findClientOrThrow(ClientPortalLink link) {
        return clientRepository.findById(link.getClientId())
                .filter(client -> client.getOwnerId().equals(link.getOwnerId()))
                .orElseThrow(() -> ApiException.notFound("Link not found"));
    }

    /** The agency's name as set in its settings, else the owner's own name. */
    private String agencyNameOf(UUID tenantId) {
        return agencyConfigRepository.findById(tenantId)
                .map(AgencyConfig::getAgencyName)
                .filter(name -> !name.isBlank())
                .or(() -> userAccountRepository.findById(tenantId).map(UserAccount::getFullName))
                .orElse(null);
    }

    private static PortalPostDto toPortalPost(Post post) {
        return new PortalPostDto(
                post.getId().toString(),
                post.getScheduledDate(),
                post.getType().name(),
                post.getTitle(),
                post.getStatus().name(),
                post.getPlatforms().stream().map(Enum::name).toList(),
                post.getCaption(),
                post.getClientDecision() != null ? post.getClientDecision().name() : null,
                post.getClientComment(),
                post.getMedia().stream()
                        .map(media -> new PortalMediaDto(media.getId().toString(), media.getKind().name(),
                                media.getOriginalName()))
                        .toList());
    }

    /**
     * A picture or video of a post the link may show: the link's own client,
     * a status the client sees, and the Content section switched on. Anything
     * else is the same 404, so a guessed id tells nothing.
     */
    @Transactional(readOnly = true)
    public PostMediaService.Content media(String token, UUID mediaId) {
        ClientPortalLink link = findLinkOrThrow(token);
        Client client = findClientOrThrow(link);
        if (accessService.disabledSectionsOf(link.getOwnerId()).contains(AppSection.CONTENT)) {
            throw ApiException.notFound("File not found");
        }
        PostMedia media = postMediaRepository.findById(mediaId)
                .filter(candidate -> candidate.getOwnerId().equals(link.getOwnerId())
                        && candidate.getClientId().equals(client.getId()))
                .orElseThrow(() -> ApiException.notFound("File not found"));
        postRepository.findById(media.getPostId())
                .filter(post -> post.getClientId().equals(client.getId())
                        && VISIBLE_STATUSES.contains(post.getStatus()))
                .orElseThrow(() -> ApiException.notFound("File not found"));
        return postMediaService.contentOf(media);
    }

    private static PortalLinkDto toLinkDto(ClientPortalLink link) {
        return new PortalLinkDto(true, link.getToken(), link.getCreatedAt());
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return YearMonth.now(clock);
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("Month must be in YYYY-MM format");
        }
    }
}
