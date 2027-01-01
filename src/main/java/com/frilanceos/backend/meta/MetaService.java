package com.frilanceos.backend.meta;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.billing.BillingProperties;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.meta.MetaGraphClient.CampaignDay;
import com.frilanceos.backend.meta.MetaGraphClient.MetaAsset;
import com.frilanceos.backend.targets.CampaignPlatform;
import com.frilanceos.backend.targets.CampaignStatus;
import com.frilanceos.backend.targets.TargetCampaign;
import com.frilanceos.backend.targets.TargetCampaignRepository;
import com.frilanceos.backend.targets.TargetCampaignStat;
import com.frilanceos.backend.targets.TargetCampaignStatRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Meta stats, stage 1: the server's own token reads the ad accounts in the site owner's Business
 * Manager, so it serves only the site owner's workspace (the owners in the free-account list),
 * never anyone else's. A client is linked to one ad account; once a day, and on demand, the last
 * 30 days of campaign numbers land in «Таргет» as Meta campaigns with daily stats.
 */
@Service
public class MetaService {

    private static final Logger log = LoggerFactory.getLogger(MetaService.class);
    static final int DAYS_BACK = 30;
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    public record MetaStatus(boolean available) {
    }

    public record MetaAccounts(List<MetaAsset> adAccounts, List<MetaAsset> instagramAccounts) {
    }

    public record MetaLinkRequest(String adAccountId, String instagramAccountId) {
    }

    public record MetaLink(String adAccountId, String instagramAccountId) {
    }

    public record SyncResult(int clients, int campaigns, int days) {
    }

    private final MetaGraphClient meta;
    private final BillingProperties billing;
    private final UserAccountRepository users;
    private final ClientRepository clients;
    private final ClientVisibility visibility;
    private final AccessService access;
    private final TargetCampaignRepository campaigns;
    private final TargetCampaignStatRepository stats;
    private final TransactionTemplate transactions;

    public MetaService(MetaGraphClient meta, BillingProperties billing, UserAccountRepository users,
                       ClientRepository clients, ClientVisibility visibility, AccessService access,
                       TargetCampaignRepository campaigns, TargetCampaignStatRepository stats,
                       TransactionTemplate transactions) {
        this.meta = meta;
        this.billing = billing;
        this.users = users;
        this.clients = clients;
        this.visibility = visibility;
        this.access = access;
        this.campaigns = campaigns;
        this.stats = stats;
        this.transactions = transactions;
    }

    /** The token belongs to the site owner's Business Manager: only their workspace may use it. */
    boolean allowed(UUID tenantId) {
        return meta.isConfigured() && !billing.freeAccountEmails().isEmpty()
                && users.findById(tenantId).map(owner -> billing.isFreeAccount(owner.getEmail())).orElse(false);
    }

    public MetaStatus status(SecurityUser user) {
        return new MetaStatus(allowed(TenantContext.currentTenantId()));
    }

    public MetaAccounts accounts(SecurityUser user) {
        requireOwner(user);
        return new MetaAccounts(meta.adAccounts(), meta.instagramAccounts());
    }

    public MetaLink linkOf(SecurityUser user, UUID clientId) {
        requireOwner(user);
        Client client = visibility.findVisibleOrThrow(user, clientId);
        return new MetaLink(client.getMetaAdAccountId(), client.getInstagramAccountId());
    }

    @Transactional
    public MetaLink link(SecurityUser user, UUID clientId, MetaLinkRequest request) {
        requireOwner(user);
        Client client = visibility.findVisibleOrThrow(user, clientId);
        String adAccount = blankToNull(request.adAccountId());
        String instagram = blankToNull(request.instagramAccountId());
        // Only ids the token itself lists: a typed id could point at someone else's account.
        if (adAccount != null && meta.adAccounts().stream().noneMatch(a -> a.id().equals(adAccount))) {
            throw ApiException.badRequest("Unknown ad account").withCode("META_UNKNOWN_AD_ACCOUNT");
        }
        if (instagram != null && meta.instagramAccounts().stream().noneMatch(a -> a.id().equals(instagram))) {
            throw ApiException.badRequest("Unknown Instagram account").withCode("META_UNKNOWN_INSTAGRAM");
        }
        client.setMetaLinks(adAccount, instagram);
        clients.save(client);
        return new MetaLink(adAccount, instagram);
    }

    /** «Оновити з Meta»: the clients this person can see and edit in «Таргет». */
    public SyncResult sync(SecurityUser user) {
        access.requireEdit(user, AppSection.TARGET);
        if (!allowed(TenantContext.currentTenantId())) {
            throw ApiException.forbidden("Meta is not connected for this workspace").withCode("META_NOT_AVAILABLE");
        }
        List<Client> linked = visibility.visibleClients(user).stream()
                .filter(client -> client.getMetaAdAccountId() != null)
                .toList();
        return importAll(linked);
    }

    @Scheduled(cron = "${app.meta.sync-cron:0 30 6 * * *}", zone = "Europe/Kyiv")
    public void dailySync() {
        if (!meta.isConfigured()) {
            return;
        }
        List<Client> linked = clients.findByMetaAdAccountIdIsNotNull().stream()
                .filter(client -> allowed(client.getOwnerId()))
                .toList();
        SyncResult result = importAll(linked);
        log.info("Meta import: {} clients, {} campaigns, {} days", result.clients(), result.campaigns(),
                result.days());
    }

    private SyncResult importAll(List<Client> linked) {
        int campaignCount = 0;
        int dayCount = 0;
        int clientCount = 0;
        LocalDate to = LocalDate.now(KYIV);
        LocalDate from = to.minusDays(DAYS_BACK);
        for (Client client : linked) {
            List<CampaignDay> days;
            try {
                days = meta.campaignDays(client.getMetaAdAccountId(), from, to);
            } catch (RuntimeException e) {
                // Class name only: an HTTP error's text can repeat the request.
                log.warn("Meta import failed for a client: {}", e.getClass().getSimpleName());
                continue;
            }
            int[] counts = transactions.execute(status -> store(client, days));
            clientCount++;
            campaignCount += counts[0];
            dayCount += counts[1];
        }
        return new SyncResult(clientCount, campaignCount, dayCount);
    }

    private int[] store(Client client, List<CampaignDay> days) {
        Map<String, List<CampaignDay>> byCampaign = new LinkedHashMap<>();
        for (CampaignDay day : days) {
            byCampaign.computeIfAbsent(day.campaignId(), id -> new java.util.ArrayList<>()).add(day);
        }
        int dayCount = 0;
        for (Map.Entry<String, List<CampaignDay>> entry : byCampaign.entrySet()) {
            List<CampaignDay> rows = entry.getValue();
            LocalDate first = rows.stream().map(CampaignDay::date).min(Comparator.naturalOrder()).orElseThrow();
            String name = rows.get(rows.size() - 1).campaignName();
            TargetCampaign campaign = campaigns.findByOwnerIdAndMetaCampaignId(client.getOwnerId(), entry.getKey())
                    .orElseGet(() -> {
                        TargetCampaign created = new TargetCampaign(client.getOwnerId(), client.getId(),
                                client.getName(), name.isBlank() ? "Meta" : name, CampaignPlatform.META,
                                CampaignStatus.ACTIVE, first, null, null, null, "Meta");
                        created.setMetaCampaignId(entry.getKey());
                        return campaigns.save(created);
                    });
            for (CampaignDay day : rows) {
                stats.findByOwnerIdAndCampaignIdAndStatDate(client.getOwnerId(), campaign.getId(), day.date())
                        .ifPresentOrElse(
                                stat -> stat.update(day.spend(), day.impressions(), day.reach(), day.clicks(),
                                        day.leads(), day.revenue()),
                                () -> stats.save(new TargetCampaignStat(client.getOwnerId(), campaign.getId(),
                                        day.date(), day.spend(), day.impressions(), day.reach(), day.clicks(),
                                        day.leads(), day.revenue())));
                dayCount++;
            }
        }
        return new int[] {byCampaign.size(), dayCount};
    }

    private void requireOwner(SecurityUser user) {
        if (!RoleAccessPolicy.forRole(user.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the workspace owner links Meta accounts").withCode("META_OWNER_ONLY");
        }
        if (!allowed(TenantContext.currentTenantId())) {
            throw ApiException.forbidden("Meta is not connected for this workspace").withCode("META_NOT_AVAILABLE");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
