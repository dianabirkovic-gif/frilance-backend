package com.frilanceos.backend.targets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStage;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignStatsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignStatRequest;
import com.frilanceos.backend.targets.dto.CampaignResponse.AnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatImportResultDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** Campaign, stat and analysis rules as plain service logic over mockable repositories — no Docker needed. */
@ExtendWith(MockitoExtension.class)
class TargetCampaignServiceTest {

    @Mock
    private TargetCampaignRepository campaignRepository;
    @Mock
    private TargetCampaignStatRepository statRepository;
    @Mock
    private TargetCampaignResultRepository resultRepository;
    @Mock
    private ClientRepository clientRepository;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private UserAccountRepository userAccountRepository;

    private TargetCampaignService service;

    private final UUID tenantId = UUID.randomUUID();
    private final SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);

    @BeforeEach
    void setUp() {
        service = new TargetCampaignService(campaignRepository, statRepository, resultRepository,
                new TargetScope(new ClientVisibility(clientRepository, clientAssigneeRepository)), accessService,
                userAccountRepository);
        TenantContext.set(tenantId, tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Client client(ClientStatus status) {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", status,
                null, null, null, null, null, null, null, ClientStage.INTRO);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        return client;
    }

    private Client visibleClient(ClientStatus status) {
        Client client = client(status);
        when(clientRepository.findById(any())).thenReturn(Optional.of(client));
        return client;
    }

    private TargetCampaign campaignOn(Client client, CampaignPlatform platform) {
        TargetCampaign campaign = new TargetCampaign(tenantId, client.getId(), client.getName(), "Осінь",
                platform, CampaignStatus.ACTIVE, LocalDate.now().minusDays(10), null, null, null, null);
        ReflectionTestUtils.setField(campaign, "id", UUID.randomUUID());
        return campaign;
    }

    private void savedCampaignsGetAnId() {
        when(campaignRepository.save(any(TargetCampaign.class))).thenAnswer(invocation -> {
            TargetCampaign saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", UUID.randomUUID());
            return saved;
        });
    }

    private TargetCampaign visibleCampaign(Client client) {
        TargetCampaign campaign = campaignOn(client, CampaignPlatform.META);
        when(campaignRepository.findById(campaign.getId())).thenReturn(Optional.of(campaign));
        return campaign;
    }

    private static CampaignStatRequest stat(LocalDate date, long impressions, long reach, long clicks) {
        return new CampaignStatRequest(date, new BigDecimal("100.00"), impressions, reach, clicks, 5L, null);
    }

    private static ApiException thrown(Throwable t) {
        assertThat(t).isInstanceOf(ApiException.class);
        return (ApiException) t;
    }

    @Test
    void refusesANewCampaignForACompletedClient() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);

        assertThatThrownBy(() -> service.createCampaign(owner, new CampaignRequest(completed.getId(), "Осінь",
                CampaignPlatform.META, null, LocalDate.now(), null, null)))
                .satisfies(t -> {
                    assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.COMPLETED_CLIENT_CODE);
                });
        verify(campaignRepository, never()).save(any());
    }

    @Test
    void aCampaignKeepsItsFunnelAndHowItWent() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        savedCampaignsGetAnId();

        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        var dto = service.createCampaign(owner, new CampaignRequest(client.getId(), "Готель, зима",
                CampaignPlatform.META, null, from, null, null, "hotel.direct-booking",
                FunnelOutcome.PARTLY, "Бронювання є, але дорогі", from, to));

        assertThat(dto.funnelKey()).isEqualTo("hotel.direct-booking");
        assertThat(dto.funnelOutcome()).isEqualTo("PARTLY");
        assertThat(dto.funnelNote()).isEqualTo("Бронювання є, але дорогі");
        assertThat(dto.funnelFrom()).isEqualTo(from);
        assertThat(dto.funnelTo()).isEqualTo(to);
    }

    @Test
    void aFunnelVerdictNeedsTheDatesTheAdsRan() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        LocalDate day = LocalDate.now();

        assertThatThrownBy(() -> service.createCampaign(owner, new CampaignRequest(client.getId(), "Готель",
                CampaignPlatform.META, null, day, null, null, "hotel.seasonal", FunnelOutcome.WORKED, null,
                null, null)))
                .satisfies(t -> assertThat(thrown(t).getCode())
                        .isEqualTo(TargetCampaignService.INVALID_FUNNEL_PERIOD_CODE));
        assertThatThrownBy(() -> service.createCampaign(owner, new CampaignRequest(client.getId(), "Готель",
                CampaignPlatform.META, null, day, null, null, "hotel.seasonal", FunnelOutcome.WORKED, null,
                day, day.minusDays(1))))
                .satisfies(t -> assertThat(thrown(t).getCode())
                        .isEqualTo(TargetCampaignService.INVALID_FUNNEL_PERIOD_CODE));
        verify(campaignRepository, never()).save(any());
    }

    @Test
    void theFunnelFiguresCoverOnlyTheDatesTheAdsRan() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        when(statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(campaign.getOwnerId(), campaign.getId()))
                .thenReturn(List.of(
                        new TargetCampaignStat(tenantId, campaign.getId(), to.plusDays(1), new BigDecimal("500"),
                                1_000, 900, 10, 1, BigDecimal.ZERO),
                        new TargetCampaignStat(tenantId, campaign.getId(), from, new BigDecimal("1000"),
                                10_000, 8_000, 200, 20, BigDecimal.ZERO)));
        when(resultRepository.findByOwnerIdAndCampaignIdOrderByPeriodToDesc(campaign.getOwnerId(), campaign.getId()))
                .thenReturn(List.of(new TargetCampaignResult(tenantId, campaign.getId(), from, to, 4,
                        new BigDecimal("3000"))));

        var dto = service.updateCampaign(owner, campaign.getId(), new CampaignRequest(client.getId(), "Готель",
                CampaignPlatform.META, null, from, null, null, "hotel.seasonal", FunnelOutcome.WORKED, null,
                from, to));

        assertThat(dto.totals().spend()).isEqualByComparingTo("1500");
        assertThat(dto.funnelTotals().spend()).isEqualByComparingTo("1000");
        assertThat(dto.funnelTotals().sales()).isEqualTo(4);
        assertThat(dto.funnelTotals().profit()).isEqualByComparingTo("2000");
        assertThat(dto.firstStatDate()).isEqualTo(from);
        assertThat(dto.lastStatDate()).isEqualTo(to.plusDays(1));
    }

    @Test
    void withoutAFunnelThereIsNoOutcome() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        savedCampaignsGetAnId();

        var dto = service.createCampaign(owner, new CampaignRequest(client.getId(), "Осінь",
                CampaignPlatform.META, null, LocalDate.now(), null, null, " ", FunnelOutcome.WORKED, "x",
                LocalDate.now(), LocalDate.now()));

        assertThat(dto.funnelKey()).isNull();
        assertThat(dto.funnelOutcome()).isNull();
        assertThat(dto.funnelNote()).isNull();
        assertThat(dto.funnelFrom()).isNull();
        assertThat(dto.funnelTotals()).isNull();
    }

    @Test
    void refusesACampaignThatEndsBeforeItStarts() {
        Client client = visibleClient(ClientStatus.ACTIVE);

        assertThatThrownBy(() -> service.createCampaign(owner, new CampaignRequest(client.getId(), "Осінь",
                CampaignPlatform.META, null, LocalDate.now(), LocalDate.now().minusDays(1), null)))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_PERIOD_CODE));
    }

    @Test
    void aCampaignOfAnotherTenantIsNotFound() {
        Client client = client(ClientStatus.ACTIVE);
        TargetCampaign foreign = new TargetCampaign(UUID.randomUUID(), client.getId(), "X", "Чужа",
                CampaignPlatform.META, CampaignStatus.ACTIVE, LocalDate.now(), null, null, null, null);
        ReflectionTestUtils.setField(foreign, "id", UUID.randomUUID());
        when(campaignRepository.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.getStats(owner, foreign.getId()))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    /** A click needs an impression, and a person reached was shown it at least once. */
    @Test
    void refusesStatsWhereClicksOrReachExceedImpressions() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);

        assertThatThrownBy(() -> service.saveStat(owner, campaign.getId(), stat(LocalDate.now(), 100, 50, 101)))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_STAT_CODE));
        assertThatThrownBy(() -> service.saveStat(owner, campaign.getId(), stat(LocalDate.now(), 100, 101, 5)))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_STAT_CODE));
        verify(statRepository, never()).save(any());
    }

    @Test
    void savingADayTwiceReplacesTheRowRatherThanAddingAnother() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);
        LocalDate day = LocalDate.now();
        TargetCampaignStat existing = new TargetCampaignStat(tenantId, campaign.getId(), day,
                new BigDecimal("10"), 100, 80, 5, 1, BigDecimal.ZERO);
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());
        when(statRepository.findByOwnerIdAndCampaignIdAndStatDate(tenantId, campaign.getId(), day))
                .thenReturn(Optional.of(existing));

        service.saveStat(owner, campaign.getId(), stat(day, 2_000, 1_500, 40));

        assertThat(existing.getImpressions()).isEqualTo(2_000);
        assertThat(existing.getSpend()).isEqualByComparingTo("100.00");
        verify(statRepository, never()).save(any());
        verify(accessService).requireEdit(owner, AppSection.TARGET);
    }

    @Test
    void analyticsGroupsByCampaignAndPlatformAndSortsBySpend() {
        Client client = client(ClientStatus.ACTIVE);
        when(clientRepository.findByOwnerId(tenantId)).thenReturn(List.of(client));
        TargetCampaign meta = campaignOn(client, CampaignPlatform.META);
        TargetCampaign google = campaignOn(client, CampaignPlatform.GOOGLE);
        when(campaignRepository.findByOwnerIdAndClientIdIn(any(), any())).thenReturn(List.of(meta, google));
        LocalDate day = LocalDate.now();
        when(statRepository.findByOwnerIdAndCampaignIdInAndStatDateBetween(any(), any(), any(), any()))
                .thenReturn(List.of(
                        new TargetCampaignStat(tenantId, meta.getId(), day, new BigDecimal("50"), 1_000, 900, 20, 2,
                                BigDecimal.ZERO),
                        new TargetCampaignStat(tenantId, google.getId(), day, new BigDecimal("300"), 5_000, 4_000,
                                100, 10, BigDecimal.ZERO)));

        AnalyticsDto result = service.analytics(owner, null, day.minusDays(6), day);

        assertThat(result.totals().spend()).isEqualByComparingTo("350");
        assertThat(result.byCampaign()).extracting(row -> row.platform()).containsExactly("GOOGLE", "META");
        assertThat(result.byPlatform()).hasSize(2);
        assertThat(result.daily()).hasSize(1);
        assertThat(result.daily().get(0).metrics().leads()).isEqualTo(12);
    }

    @Test
    void analyticsCountsAPeriodResultOnTheDayItsPeriodEnds() {
        Client client = client(ClientStatus.ACTIVE);
        when(clientRepository.findByOwnerId(tenantId)).thenReturn(List.of(client));
        TargetCampaign meta = campaignOn(client, CampaignPlatform.META);
        when(campaignRepository.findByOwnerIdAndClientIdIn(any(), any())).thenReturn(List.of(meta));
        LocalDate day = LocalDate.now();
        when(statRepository.findByOwnerIdAndCampaignIdInAndStatDateBetween(any(), any(), any(), any()))
                .thenReturn(List.of(new TargetCampaignStat(tenantId, meta.getId(), day.minusDays(3),
                        new BigDecimal("1000"), 10_000, 8_000, 200, 20, BigDecimal.ZERO)));
        when(resultRepository.findByOwnerIdAndCampaignIdInAndPeriodToBetween(any(), any(), any(), any()))
                .thenReturn(List.of(new TargetCampaignResult(tenantId, meta.getId(), day.minusDays(6), day, 5,
                        new BigDecimal("4000"))));

        AnalyticsDto result = service.analytics(owner, null, day.minusDays(6), day);

        assertThat(result.totals().sales()).isEqualTo(5);
        assertThat(result.totals().profit()).isEqualByComparingTo("3000");
        assertThat(result.byCampaign()).singleElement().satisfies(row -> assertThat(row.metrics().sales()).isEqualTo(5));
        assertThat(result.daily()).extracting(row -> row.date()).containsExactly(day.minusDays(3), day);
    }

    @Test
    void aResultPeriodMustRunForward() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign meta = campaignOn(client, CampaignPlatform.META);
        when(campaignRepository.findById(meta.getId())).thenReturn(Optional.of(meta));
        LocalDate day = LocalDate.now();

        assertThatThrownBy(() -> service.createResult(owner, meta.getId(),
                new com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest(
                        day, day.minusDays(1), 1L, BigDecimal.TEN)))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_RESULT_CODE));
        verify(resultRepository, never()).save(any());
    }

    @Test
    void aSalesFileReplacesADayItAlreadyHasAndAddsTheRest() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign meta = campaignOn(client, CampaignPlatform.META);
        when(campaignRepository.findById(meta.getId())).thenReturn(Optional.of(meta));
        LocalDate day = LocalDate.now();
        TargetCampaignResult known = new TargetCampaignResult(meta.getOwnerId(), meta.getId(), day, day, 3L,
                new BigDecimal("900"));
        when(resultRepository.findByOwnerIdAndCampaignIdOrderByPeriodToDesc(meta.getOwnerId(), meta.getId()))
                .thenReturn(List.of(known));

        var result = service.importResults(owner, meta.getId(),
                new com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignResultsRequest(List.of(
                        new com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest(
                                day, day, 95L, new BigDecimal("28500")),
                        new com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest(
                                day.minusDays(1), day.minusDays(1), 100L, new BigDecimal("30000")))));

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.updated()).isEqualTo(1);
        assertThat(known.getSales()).isEqualTo(95L);
        verify(resultRepository).save(any(TargetCampaignResult.class));
    }

    @Test
    void aSalesFileWithTheSameDayTwiceIsRefused() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign meta = campaignOn(client, CampaignPlatform.META);
        when(campaignRepository.findById(meta.getId())).thenReturn(Optional.of(meta));
        LocalDate day = LocalDate.now();
        var row = new com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest(
                day, day, 1L, BigDecimal.TEN);

        assertThatThrownBy(() -> service.importResults(owner, meta.getId(),
                new com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignResultsRequest(List.of(row, row))))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_RESULT_CODE));
        verify(resultRepository, never()).save(any());
    }

    @Test
    void analyticsRefusesAnInvertedOrOversizedPeriod() {
        LocalDate day = LocalDate.now();

        assertThatThrownBy(() -> service.analytics(owner, null, day, day.minusDays(1)))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_PERIOD_CODE));
        assertThatThrownBy(() -> service.analytics(owner, null, day.minusDays(400), day))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_PERIOD_CODE));
    }

    // ---- Import from an ad cabinet's export ----

    @Test
    void importAddsNewDaysAndReplacesExistingOnesAndCountsBoth() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);
        LocalDate day1 = LocalDate.now().minusDays(2);
        LocalDate day2 = LocalDate.now().minusDays(1);
        TargetCampaignStat existing = new TargetCampaignStat(tenantId, campaign.getId(), day1,
                new BigDecimal("1"), 10, 8, 1, 0, BigDecimal.ZERO);
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());
        when(statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(tenantId, campaign.getId()))
                .thenReturn(List.of(existing));
        when(statRepository.save(any(TargetCampaignStat.class))).thenAnswer(invocation -> invocation.getArgument(0));

        StatImportResultDto result = service.importStats(owner, campaign.getId(), new BulkCampaignStatsRequest(
                List.of(stat(day1, 1_000, 800, 40), stat(day2, 2_000, 1_500, 60))));

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.updated()).isEqualTo(1);
        // The existing day was replaced in place, not duplicated.
        assertThat(existing.getImpressions()).isEqualTo(1_000);
        verify(statRepository).save(any(TargetCampaignStat.class));
        verify(accessService).requireEdit(owner, AppSection.TARGET);
    }

    /** All or nothing: a bad row means no row is saved. */
    @Test
    void importSavesNothingWhenAnyRowIsInvalid() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);
        when(statRepository.findByOwnerIdAndCampaignIdOrderByStatDateDesc(tenantId, campaign.getId()))
                .thenReturn(List.of());
        when(statRepository.save(any(TargetCampaignStat.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> service.importStats(owner, campaign.getId(), new BulkCampaignStatsRequest(List.of(
                stat(LocalDate.now().minusDays(2), 1_000, 800, 40),
                stat(LocalDate.now().minusDays(1), 100, 50, 999)))))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_STAT_CODE));
    }

    @Test
    void importRefusesTheSameDateTwiceRatherThanKeepingTheLast() {
        Client client = visibleClient(ClientStatus.ACTIVE);
        TargetCampaign campaign = visibleCampaign(client);
        LocalDate day = LocalDate.now();

        assertThatThrownBy(() -> service.importStats(owner, campaign.getId(), new BulkCampaignStatsRequest(
                List.of(stat(day, 1_000, 800, 40), stat(day, 2_000, 1_500, 60)))))
                .satisfies(t -> assertThat(thrown(t).getCode()).isEqualTo(TargetCampaignService.INVALID_STAT_CODE));
        verify(statRepository, never()).save(any());
    }

    @Test
    void importIntoACampaignOfAnotherTenantIsNotFound() {
        Client client = client(ClientStatus.ACTIVE);
        TargetCampaign foreign = new TargetCampaign(UUID.randomUUID(), client.getId(), "X", "Чужа",
                CampaignPlatform.META, CampaignStatus.ACTIVE, LocalDate.now(), null, null, null, null);
        ReflectionTestUtils.setField(foreign, "id", UUID.randomUUID());
        when(campaignRepository.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.importStats(owner, foreign.getId(), new BulkCampaignStatsRequest(
                List.of(stat(LocalDate.now(), 1_000, 800, 40)))))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
