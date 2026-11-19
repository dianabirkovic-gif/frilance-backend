package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One campaign's numbers for one day, entered by hand. At most one row per campaign per day. */
@Entity
@Table(name = "target_campaign_stat")
public class TargetCampaignStat extends TenantScopedEntity {

    @Column(name = "campaign_id", nullable = false, updatable = false)
    private UUID campaignId;

    @Column(name = "stat_date", nullable = false)
    private LocalDate statDate;

    @Column(nullable = false)
    private BigDecimal spend;

    @Column(nullable = false)
    private long impressions;

    @Column(nullable = false)
    private long reach;

    @Column(nullable = false)
    private long clicks;

    @Column(nullable = false)
    private long leads;

    @Column(nullable = false)
    private BigDecimal revenue;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TargetCampaignStat() {
    }

    public TargetCampaignStat(UUID ownerId, UUID campaignId, LocalDate statDate, BigDecimal spend, long impressions,
                              long reach, long clicks, long leads, BigDecimal revenue) {
        super(ownerId);
        this.campaignId = campaignId;
        this.statDate = statDate;
        this.spend = spend;
        this.impressions = impressions;
        this.reach = reach;
        this.clicks = clicks;
        this.leads = leads;
        this.revenue = revenue;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public LocalDate getStatDate() {
        return statDate;
    }

    public BigDecimal getSpend() {
        return spend;
    }

    public long getImpressions() {
        return impressions;
    }

    public long getReach() {
        return reach;
    }

    public long getClicks() {
        return clicks;
    }

    public long getLeads() {
        return leads;
    }

    public BigDecimal getRevenue() {
        return revenue;
    }

    public void update(BigDecimal spend, long impressions, long reach, long clicks, long leads, BigDecimal revenue) {
        this.spend = spend;
        this.impressions = impressions;
        this.reach = reach;
        this.clicks = clicks;
        this.leads = leads;
        this.revenue = revenue;
        this.updatedAt = Instant.now();
    }
}
