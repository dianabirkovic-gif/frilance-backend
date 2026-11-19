package com.frilanceos.backend.targets;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignStatsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignStatRequest;
import com.frilanceos.backend.targets.dto.CampaignResponse.AnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignListDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignStatsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.DailyAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.MetricsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.PlatformAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatImportResultDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatRowDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ad campaigns, their hand-entered daily statistics, and the analysis over them.
 *
 * <p>Same two checks as the rest of the section: {@link AccessService} — may
 * this member open / write in Таргет at all — and {@link TargetScope} — whose
 * campaigns are these. Every query is scoped to the tenant.
 */
@Service
public class TargetCampaignService {

    static final String COMPLETED_CLIENT_CODE = TargetService.COMPLETED_CLIENT_CODE;
    static final String INVALID_STAT_CODE = "INVALID_CAMPAIGN_STAT";
    static final String INVALID_PERIOD_CODE = "INVALID_CAMPAIGN_PERIOD";

    /** The analysis window is bounded so one request cannot ask for years of daily rows. */
    static final int MAX_ANALYSIS_DAYS = 366;
    private static final int DEFAULT_ANALYSIS_DAYS = 30;

    private final TargetCampaignRepository campaignRepository;
    private final TargetCampaignStatRepository statRepository;
    private final TargetScope scope;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;

    public TargetCampaignService(TargetCampaignRepository campaignRepository,
                                 TargetCampaignStatRepository statRepository, TargetScope scope,
                                 AccessService accessService, UserAccountRepository userAccountRepository) {
        this.campaignRepository = campaignRepository;
        this.statRepository = statRepository;
        this.scope = scope;
        this.accessService = accessService;
        this.userAccountRepository = userAccountRepository;
    }

    // ---- Campaigns ---------------------------------------------------------

    @Transactional(readOnly = true)
    public CampaignListDto listCampaigns(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.TARGET);
        List<Client> clients = scope.visibleClients(currentUser);
        Set<UUID> clientIds = scope.queriedClientIds(currentUser, clientId, clients);

        List<TargetCampaign> campaigns = clientIds.isEmpty()
                ? List.of()
                : campaignRepository.findByOwnerIdAndClientIdIn(TenantContext.currentTenantId(), clientIds);
        Map<UUID, List<TargetCampaignStat>> stats = statsByCampaign(campaigns);

        return new CampaignListDto(
                clientId != null ? clientId.toString() : null,
                scope.picker(clients),
                campaigns.stream()
                        .sorted(Comparator.comparing(TargetCampaign::getStartDate).reversed()
                                .thenComparing(TargetCampaign::getName))
                        .map(campaign -> toDto(campaign, stats.getOrDefault(campaign.getId(), List.of())))
                        .toList());
    }

    @Transactional
    public CampaignDto createCampaign(SecurityUser currentUser, CampaignRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        Client client = scope.visibleClient(currentUser, request.clientId());
        if (TargetScope.isCompleted(client)) {
            throw ApiException.badRequest("Cannot add a campaign for a completed client")
                    .withCode(COMPLETED_CLIENT_CODE);
        }
        requirePeriod(request.startDate(), request.endDate());

        TargetCampaign campaign = new TargetCampaign(
                TenantContext.currentTenantId(), client.getId(), client.getName(), request.name().trim(),
                request.platform(), request.status() != null ? request.status() : CampaignStatus.ACTIVE,
                request.startDate(), request.endDate(), request.budget(),
                currentUser.getUserId(), authorNameOf(currentUser));
        campaignRepository.save(campaign);
        return toDto(campaign, List.of());
    }

    @Transactional
    public CampaignDto updateCampaign(SecurityUser currentUser, UUID campaignId, CampaignRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        // Re-resolved rather than trusted: moving a campaign to a client the member cannot see
        // would hand it to someone else's board and take it out of their reach in one write.
        Client client = scope.visibleClient(currentUser, request.clientId());
        requirePeriod(request.startDate(), request.endDate());

        campaign.update(client.getId(), client.getName(), request.name().trim(), request.platform(),
                request.status() != null ? request.status() : campaign.getStatus(),
                request.startDate(), request.endDate(), request.budget());
        return toDto(campaign, statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(
                campaign.getOwnerId(), campaign.getId()));
    }

    @Transactional
    public void deleteCampaign(SecurityUser currentUser, UUID campaignId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        campaignRepository.delete(findVisibleOrThrow(currentUser, campaignId));
    }

    // ---- Daily statistics --------------------------------------------------

    @Transactional(readOnly = true)
    public CampaignStatsDto getStats(SecurityUser currentUser, UUID campaignId) {
        accessService.requireView(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        List<TargetCampaignStat> rows = statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(
                campaign.getOwnerId(), campaign.getId());
        return new CampaignStatsDto(toDto(campaign, rows),
                rows.stream().map(row -> new StatRowDto(row.getId().toString(), row.getStatDate(),
                        toMetrics(CampaignMetrics.of(List.of(row))))).toList());
    }

    /** Creates the day's row, or replaces it when that date already has one. */
    @Transactional
    public StatRowDto saveStat(SecurityUser currentUser, UUID campaignId, CampaignStatRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);

        TargetCampaignStat existing = statRepository
                .findByOwnerIdAndCampaignIdAndStatDate(campaign.getOwnerId(), campaign.getId(), request.statDate())
                .orElse(null);
        TargetCampaignStat stat = upsert(campaign, existing, request);
        return new StatRowDto(stat.getId().toString(), stat.getStatDate(),
                toMetrics(CampaignMetrics.of(List.of(stat))));
    }

    /**
     * Imports many days at once (an ad cabinet's export). The same rules as
     * {@link #saveStat} apply to every row, and the whole request is one
     * transaction: if any row is refused none of them are saved. A date that
     * already has a row is replaced, so uploading the same file twice changes
     * nothing the second time.
     */
    @Transactional
    public StatImportResultDto importStats(SecurityUser currentUser, UUID campaignId,
                                           BulkCampaignStatsRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);

        Set<LocalDate> seen = new HashSet<>();
        for (CampaignStatRequest row : request.rows()) {
            // Two rows for one day would silently keep only the last — refuse instead of guessing.
            if (!seen.add(row.statDate())) {
                throw ApiException.badRequest("The same date appears more than once: " + row.statDate())
                        .withCode(INVALID_STAT_CODE);
            }
        }

        // One query for what is there, not one per row.
        Map<LocalDate, TargetCampaignStat> existing = statRepository
                .findByOwnerIdAndCampaignIdOrderByStatDateDesc(campaign.getOwnerId(), campaign.getId())
                .stream()
                .collect(Collectors.toMap(TargetCampaignStat::getStatDate, stat -> stat));

        int created = 0;
        int updated = 0;
        for (CampaignStatRequest row : request.rows()) {
            TargetCampaignStat current = existing.get(row.statDate());
            upsert(campaign, current, row);
            if (current == null) {
                created++;
            } else {
                updated++;
            }
        }
        return new StatImportResultDto(created, updated);
    }

    /** Validates one day and creates or updates its row. {@code existing} is the date's current row, or null. */
    private TargetCampaignStat upsert(TargetCampaign campaign, TargetCampaignStat existing,
                                      CampaignStatRequest request) {
        long reach = request.reach();
        long impressions = request.impressions();
        long clicks = request.clicks();
        // A click needs an impression, and a person reached was shown it at least once.
        if (clicks > impressions || reach > impressions) {
            throw ApiException.badRequest("Clicks and reach cannot exceed impressions (" + request.statDate() + ")")
                    .withCode(INVALID_STAT_CODE);
        }
        BigDecimal revenue = request.revenue() != null ? request.revenue() : BigDecimal.ZERO;

        if (existing == null) {
            return statRepository.save(new TargetCampaignStat(campaign.getOwnerId(), campaign.getId(),
                    request.statDate(), request.spend(), impressions, reach, clicks, request.leads(), revenue));
        }
        existing.update(request.spend(), impressions, reach, clicks, request.leads(), revenue);
        return existing;
    }

    @Transactional
    public void deleteStat(SecurityUser currentUser, UUID campaignId, UUID statId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        TargetCampaignStat stat = statRepository
                .findByOwnerIdAndCampaignIdAndId(campaign.getOwnerId(), campaign.getId(), statId)
                .orElseThrow(() -> ApiException.notFound("Statistics row not found"));
        statRepository.delete(stat);
    }

    // ---- Analysis ----------------------------------------------------------

    /**
     * Totals, per-campaign, per-platform and per-day figures for one period, for
     * one client or for every client the caller may see. Defaults to the last 30
     * days. Ratios come from the sums (see {@link CampaignMetrics}).
     */
    @Transactional(readOnly = true)
    public AnalyticsDto analytics(SecurityUser currentUser, UUID clientId, LocalDate from, LocalDate to) {
        accessService.requireView(currentUser, AppSection.TARGET);
        LocalDate end = to != null ? to : LocalDate.now();
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_ANALYSIS_DAYS - 1L);
        if (start.isAfter(end) || ChronoUnit.DAYS.between(start, end) >= MAX_ANALYSIS_DAYS) {
            throw ApiException.badRequest("Period must be at most " + MAX_ANALYSIS_DAYS + " days, start before end")
                    .withCode(INVALID_PERIOD_CODE);
        }

        List<Client> clients = scope.visibleClients(currentUser);
        Set<UUID> clientIds = scope.queriedClientIds(currentUser, clientId, clients);
        UUID tenantId = TenantContext.currentTenantId();

        List<TargetCampaign> campaigns = clientIds.isEmpty()
                ? List.of()
                : campaignRepository.findByOwnerIdAndClientIdIn(tenantId, clientIds);
        Map<UUID, TargetCampaign> campaignById = campaigns.stream()
                .collect(Collectors.toMap(TargetCampaign::getId, campaign -> campaign));
        List<TargetCampaignStat> stats = campaigns.isEmpty()
                ? List.of()
                : statRepository.findByOwnerIdAndCampaignIdInAndStatDateBetween(
                        tenantId, campaignById.keySet(), start, end);

        Map<UUID, List<TargetCampaignStat>> byCampaign = stats.stream()
                .collect(Collectors.groupingBy(TargetCampaignStat::getCampaignId));
        Map<CampaignPlatform, List<TargetCampaignStat>> byPlatform = new EnumMap<>(CampaignPlatform.class);
        for (TargetCampaignStat stat : stats) {
            byPlatform.computeIfAbsent(campaignById.get(stat.getCampaignId()).getPlatform(), k -> new java.util.ArrayList<>())
                    .add(stat);
        }
        Map<LocalDate, List<TargetCampaignStat>> byDay = new TreeMap<>(stats.stream()
                .collect(Collectors.groupingBy(TargetCampaignStat::getStatDate)));

        return new AnalyticsDto(
                clientId != null ? clientId.toString() : null,
                start,
                end,
                scope.picker(clients),
                toMetrics(CampaignMetrics.of(stats)),
                byCampaign.entrySet().stream()
                        .map(entry -> {
                            TargetCampaign campaign = campaignById.get(entry.getKey());
                            return new CampaignAnalyticsDto(campaign.getId().toString(), campaign.getName(),
                                    campaign.getClientName(), campaign.getPlatform().name(),
                                    toMetrics(CampaignMetrics.of(entry.getValue())));
                        })
                        .sorted(Comparator.comparing((CampaignAnalyticsDto row) -> row.metrics().spend()).reversed()
                                .thenComparing(CampaignAnalyticsDto::name))
                        .toList(),
                byPlatform.entrySet().stream()
                        .map(entry -> new PlatformAnalyticsDto(entry.getKey().name(),
                                toMetrics(CampaignMetrics.of(entry.getValue()))))
                        .toList(),
                byDay.entrySet().stream()
                        .map(entry -> new DailyAnalyticsDto(entry.getKey(),
                                toMetrics(CampaignMetrics.of(entry.getValue()))))
                        .toList());
    }

    // ---- Shared ------------------------------------------------------------

    /** Reachable when it is this tenant's <em>and</em> its client is one the caller may see; 404 for both. */
    TargetCampaign findVisibleOrThrow(SecurityUser currentUser, UUID campaignId) {
        TargetCampaign campaign = campaignRepository.findById(campaignId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Campaign not found"));
        try {
            scope.visibleClient(currentUser, campaign.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Campaign not found");
        }
        return campaign;
    }

    private Map<UUID, List<TargetCampaignStat>> statsByCampaign(Collection<TargetCampaign> campaigns) {
        if (campaigns.isEmpty()) {
            return Map.of();
        }
        return statRepository.findByOwnerIdAndCampaignIdIn(TenantContext.currentTenantId(),
                        campaigns.stream().map(TargetCampaign::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(TargetCampaignStat::getCampaignId));
    }

    private static void requirePeriod(LocalDate start, LocalDate end) {
        if (end != null && end.isBefore(start)) {
            throw ApiException.badRequest("End date cannot be before the start date")
                    .withCode(INVALID_PERIOD_CODE);
        }
    }

    private String authorNameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .map(UserAccount::getFullName)
                .orElse(null);
    }

    private static CampaignDto toDto(TargetCampaign campaign, List<TargetCampaignStat> stats) {
        return new CampaignDto(
                campaign.getId().toString(),
                campaign.getClientId().toString(),
                campaign.getClientName(),
                campaign.getName(),
                campaign.getPlatform().name(),
                campaign.getStatus().name(),
                campaign.getStartDate(),
                campaign.getEndDate(),
                campaign.getBudget(),
                toMetrics(CampaignMetrics.of(stats)),
                stats.size());
    }

    private static MetricsDto toMetrics(CampaignMetrics m) {
        return new MetricsDto(m.spend(), m.impressions(), m.reach(), m.clicks(), m.leads(), m.revenue(),
                m.ctr(), m.cpc(), m.cpl(), m.cpm(), m.roas());
    }
}
