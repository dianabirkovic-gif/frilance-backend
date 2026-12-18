package com.frilanceos.backend.targets;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignResultsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignStatsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignStatRequest;
import com.frilanceos.backend.targets.dto.CampaignResponse.AnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignListDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignStatsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.DailyAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.MetricsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.PlatformAnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.ResultRowDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatImportResultDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatRowDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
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
    static final String INVALID_RESULT_CODE = "INVALID_CAMPAIGN_RESULT";
    static final String INVALID_FUNNEL_PERIOD_CODE = "INVALID_FUNNEL_PERIOD";

    /** The analysis window is bounded so one request cannot ask for years of daily rows. */
    static final int MAX_ANALYSIS_DAYS = 366;
    private static final int DEFAULT_ANALYSIS_DAYS = 30;

    private final TargetCampaignRepository campaignRepository;
    private final TargetCampaignStatRepository statRepository;
    private final TargetCampaignResultRepository resultRepository;
    private final TargetScope scope;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;

    public TargetCampaignService(TargetCampaignRepository campaignRepository,
                                 TargetCampaignStatRepository statRepository,
                                 TargetCampaignResultRepository resultRepository, TargetScope scope,
                                 AccessService accessService, UserAccountRepository userAccountRepository) {
        this.campaignRepository = campaignRepository;
        this.statRepository = statRepository;
        this.resultRepository = resultRepository;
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
        Map<UUID, List<TargetCampaignResult>> results = resultsByCampaign(campaigns);

        return new CampaignListDto(
                clientId != null ? clientId.toString() : null,
                scope.picker(clients),
                campaigns.stream()
                        .sorted(Comparator.comparing(TargetCampaign::getStartDate).reversed()
                                .thenComparing(TargetCampaign::getName))
                        .map(campaign -> toDto(campaign, stats.getOrDefault(campaign.getId(), List.of()),
                                results.getOrDefault(campaign.getId(), List.of())))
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
        requireFunnelPeriod(request);

        TargetCampaign campaign = new TargetCampaign(
                TenantContext.currentTenantId(), client.getId(), client.getName(), request.name().trim(),
                request.platform(), request.status() != null ? request.status() : CampaignStatus.ACTIVE,
                request.startDate(), request.endDate(), request.budget(),
                currentUser.getUserId(), authorNameOf(currentUser));
        applyFunnel(campaign, request);
        campaignRepository.save(campaign);
        return toDto(campaign, List.of(), List.of());
    }

    @Transactional
    public CampaignDto updateCampaign(SecurityUser currentUser, UUID campaignId, CampaignRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        // Re-resolved rather than trusted: moving a campaign to a client the member cannot see
        // would hand it to someone else's board and take it out of their reach in one write.
        Client client = scope.visibleClient(currentUser, request.clientId());
        requirePeriod(request.startDate(), request.endDate());
        requireFunnelPeriod(request);

        campaign.update(client.getId(), client.getName(), request.name().trim(), request.platform(),
                request.status() != null ? request.status() : campaign.getStatus(),
                request.startDate(), request.endDate(), request.budget());
        applyFunnel(campaign, request);
        return toDto(campaign,
                statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(campaign.getOwnerId(), campaign.getId()),
                resultRepository.findByOwnerIdAndCampaignIdOrderByPeriodToDesc(campaign.getOwnerId(),
                        campaign.getId()));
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
        List<TargetCampaignResult> results = resultRepository.findByOwnerIdAndCampaignIdOrderByPeriodToDesc(
                campaign.getOwnerId(), campaign.getId());
        return new CampaignStatsDto(toDto(campaign, rows, results),
                rows.stream().map(row -> new StatRowDto(row.getId().toString(), row.getStatDate(),
                        toMetrics(CampaignMetrics.of(List.of(row))))).toList(),
                results.stream().map(TargetCampaignService::toResultDto).toList());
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

    // ---- Period results: sales and revenue -----------------------------------

    @Transactional
    public ResultRowDto createResult(SecurityUser currentUser, UUID campaignId, CampaignResultRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        requireResultPeriod(request);
        TargetCampaignResult result = resultRepository.save(new TargetCampaignResult(campaign.getOwnerId(),
                campaign.getId(), request.periodFrom(), request.periodTo(), request.sales(), request.revenue()));
        return toResultDto(result);
    }

    @Transactional
    public ResultRowDto updateResult(SecurityUser currentUser, UUID campaignId, UUID resultId,
                                     CampaignResultRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaignResult result = findResultOrThrow(currentUser, campaignId, resultId);
        requireResultPeriod(request);
        result.update(request.periodFrom(), request.periodTo(), request.sales(), request.revenue());
        return toResultDto(result);
    }

    /**
     * Many periods at once, from a sales file. All or nothing; a period that already has a
     * row (same first and last day) is replaced, so loading the same file twice adds nothing.
     */
    @Transactional
    public StatImportResultDto importResults(SecurityUser currentUser, UUID campaignId,
                                             BulkCampaignResultsRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);

        Set<String> seen = new HashSet<>();
        for (CampaignResultRequest row : request.rows()) {
            requireResultPeriod(row);
            if (!seen.add(row.periodFrom() + "/" + row.periodTo())) {
                throw ApiException.badRequest("The same period appears more than once: " + row.periodFrom()
                        + " – " + row.periodTo()).withCode(INVALID_RESULT_CODE);
            }
        }

        Map<String, TargetCampaignResult> existing = new HashMap<>();
        for (TargetCampaignResult result : resultRepository.findByOwnerIdAndCampaignIdOrderByPeriodToDesc(
                campaign.getOwnerId(), campaign.getId())) {
            existing.putIfAbsent(result.getPeriodFrom() + "/" + result.getPeriodTo(), result);
        }

        int created = 0;
        int updated = 0;
        for (CampaignResultRequest row : request.rows()) {
            TargetCampaignResult current = existing.get(row.periodFrom() + "/" + row.periodTo());
            if (current == null) {
                resultRepository.save(new TargetCampaignResult(campaign.getOwnerId(), campaign.getId(),
                        row.periodFrom(), row.periodTo(), row.sales(), row.revenue()));
                created++;
            } else {
                current.update(row.periodFrom(), row.periodTo(), row.sales(), row.revenue());
                updated++;
            }
        }
        return new StatImportResultDto(created, updated);
    }

    @Transactional
    public void deleteResult(SecurityUser currentUser, UUID campaignId, UUID resultId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        resultRepository.delete(findResultOrThrow(currentUser, campaignId, resultId));
    }

    private TargetCampaignResult findResultOrThrow(SecurityUser currentUser, UUID campaignId, UUID resultId) {
        TargetCampaign campaign = findVisibleOrThrow(currentUser, campaignId);
        return resultRepository.findByOwnerIdAndCampaignIdAndId(campaign.getOwnerId(), campaign.getId(), resultId)
                .orElseThrow(() -> ApiException.notFound("Result not found"));
    }

    /** A period runs forward and covers at most the analysis window, so it can always be shown whole. */
    private static void requireResultPeriod(CampaignResultRequest request) {
        if (request.periodTo().isBefore(request.periodFrom())
                || ChronoUnit.DAYS.between(request.periodFrom(), request.periodTo()) >= MAX_ANALYSIS_DAYS) {
            throw ApiException.badRequest("The period must run forward and be at most " + MAX_ANALYSIS_DAYS
                    + " days").withCode(INVALID_RESULT_CODE);
        }
    }

    private static ResultRowDto toResultDto(TargetCampaignResult result) {
        return new ResultRowDto(result.getId().toString(), result.getPeriodFrom(), result.getPeriodTo(),
                result.getSales(), result.getRevenue());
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

        // A period result counts on the day its period ends.
        List<TargetCampaignResult> results = campaigns.isEmpty()
                ? List.of()
                : resultRepository.findByOwnerIdAndCampaignIdInAndPeriodToBetween(
                        tenantId, campaignById.keySet(), start, end);

        Map<UUID, Slice> byCampaign = new java.util.LinkedHashMap<>();
        Map<CampaignPlatform, Slice> byPlatform = new EnumMap<>(CampaignPlatform.class);
        Map<LocalDate, Slice> byDay = new TreeMap<>();
        for (TargetCampaignStat stat : stats) {
            CampaignPlatform platform = campaignById.get(stat.getCampaignId()).getPlatform();
            byCampaign.computeIfAbsent(stat.getCampaignId(), k -> new Slice()).stats.add(stat);
            byPlatform.computeIfAbsent(platform, k -> new Slice()).stats.add(stat);
            byDay.computeIfAbsent(stat.getStatDate(), k -> new Slice()).stats.add(stat);
        }
        for (TargetCampaignResult result : results) {
            CampaignPlatform platform = campaignById.get(result.getCampaignId()).getPlatform();
            byCampaign.computeIfAbsent(result.getCampaignId(), k -> new Slice()).results.add(result);
            byPlatform.computeIfAbsent(platform, k -> new Slice()).results.add(result);
            byDay.computeIfAbsent(result.getPeriodTo(), k -> new Slice()).results.add(result);
        }

        return new AnalyticsDto(
                clientId != null ? clientId.toString() : null,
                start,
                end,
                scope.picker(clients),
                toMetrics(CampaignMetrics.of(stats, results)),
                byCampaign.entrySet().stream()
                        .map(entry -> {
                            TargetCampaign campaign = campaignById.get(entry.getKey());
                            return new CampaignAnalyticsDto(campaign.getId().toString(), campaign.getName(),
                                    campaign.getClientName(), campaign.getPlatform().name(),
                                    entry.getValue().metrics());
                        })
                        .sorted(Comparator.comparing((CampaignAnalyticsDto row) -> row.metrics().spend()).reversed()
                                .thenComparing(CampaignAnalyticsDto::name))
                        .toList(),
                byPlatform.entrySet().stream()
                        .map(entry -> new PlatformAnalyticsDto(entry.getKey().name(), entry.getValue().metrics()))
                        .toList(),
                byDay.entrySet().stream()
                        .map(entry -> new DailyAnalyticsDto(entry.getKey(), entry.getValue().metrics()))
                        .toList());
    }

    /** The daily rows and the period results that fall into one group of the analysis. */
    private static final class Slice {
        private final List<TargetCampaignStat> stats = new ArrayList<>();
        private final List<TargetCampaignResult> results = new ArrayList<>();

        private MetricsDto metrics() {
            return toMetrics(CampaignMetrics.of(stats, results));
        }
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

    private Map<UUID, List<TargetCampaignResult>> resultsByCampaign(Collection<TargetCampaign> campaigns) {
        if (campaigns.isEmpty()) {
            return Map.of();
        }
        return resultRepository.findByOwnerIdAndCampaignIdIn(TenantContext.currentTenantId(),
                        campaigns.stream().map(TargetCampaign::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(TargetCampaignResult::getCampaignId));
    }

    /** A verdict on a funnel needs the dates the ads ran: a week and a year are not the same result. */
    private static void requireFunnelPeriod(CampaignRequest request) {
        boolean judged = blankToNull(request.funnelKey()) != null && request.funnelOutcome() != null;
        if (!judged) {
            return;
        }
        if (request.funnelFrom() == null || request.funnelTo() == null
                || request.funnelTo().isBefore(request.funnelFrom())) {
            throw ApiException.badRequest("A funnel outcome needs the dates the ads ran")
                    .withCode(INVALID_FUNNEL_PERIOD_CODE);
        }
    }

    private static void applyFunnel(TargetCampaign campaign, CampaignRequest request) {
        campaign.setFunnel(blankToNull(request.funnelKey()), request.funnelOutcome(),
                blankToNull(request.funnelNote()), request.funnelFrom(), request.funnelTo());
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

    private static CampaignDto toDto(TargetCampaign campaign, List<TargetCampaignStat> stats,
                                     List<TargetCampaignResult> results) {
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
                toMetrics(CampaignMetrics.of(stats, results)),
                stats.size(),
                campaign.getFunnelKey(),
                campaign.getFunnelOutcome() == null ? null : campaign.getFunnelOutcome().name(),
                campaign.getFunnelNote(),
                campaign.getFunnelFrom(),
                campaign.getFunnelTo(),
                funnelTotals(campaign, stats, results),
                stats.stream().map(TargetCampaignStat::getStatDate).min(LocalDate::compareTo).orElse(null),
                stats.stream().map(TargetCampaignStat::getStatDate).max(LocalDate::compareTo).orElse(null));
    }

    /**
     * The figures for the funnel's period: the days inside it, and the client's
     * results that end inside it (a result counts on its last day, as in the analysis).
     */
    private static MetricsDto funnelTotals(TargetCampaign campaign, List<TargetCampaignStat> stats,
                                           List<TargetCampaignResult> results) {
        LocalDate from = campaign.getFunnelFrom();
        LocalDate to = campaign.getFunnelTo();
        if (from == null || to == null) {
            return null;
        }
        return toMetrics(CampaignMetrics.of(
                stats.stream().filter(stat -> within(stat.getStatDate(), from, to)).toList(),
                results.stream().filter(result -> within(result.getPeriodTo(), from, to)).toList()));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return !day.isBefore(from) && !day.isAfter(to);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static MetricsDto toMetrics(CampaignMetrics m) {
        return new MetricsDto(m.spend(), m.impressions(), m.reach(), m.clicks(), m.leads(), m.revenue(),
                m.ctr(), m.cpc(), m.cpl(), m.cpm(), m.roas(), m.sales(), m.costPerSale(), m.leadToSale(),
                m.profit());
    }
}
