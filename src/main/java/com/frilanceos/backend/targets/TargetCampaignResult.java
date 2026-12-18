package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * What a campaign brought in over a period (a week, a month): sales and revenue as
 * the client reports them. Counted in the analysis on {@link #getPeriodTo()}.
 */
@Entity
@Table(name = "target_campaign_result")
public class TargetCampaignResult extends TenantScopedEntity {

    @Column(name = "campaign_id", nullable = false, updatable = false)
    private UUID campaignId;

    @Column(name = "period_from", nullable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false)
    private LocalDate periodTo;

    @Column(nullable = false)
    private long sales;

    @Column(nullable = false)
    private BigDecimal revenue;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TargetCampaignResult() {
    }

    public TargetCampaignResult(UUID ownerId, UUID campaignId, LocalDate periodFrom, LocalDate periodTo, long sales,
                                BigDecimal revenue) {
        super(ownerId);
        this.campaignId = campaignId;
        this.periodFrom = periodFrom;
        this.periodTo = periodTo;
        this.sales = sales;
        this.revenue = revenue;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public long getSales() {
        return sales;
    }

    public BigDecimal getRevenue() {
        return revenue;
    }

    public void update(LocalDate periodFrom, LocalDate periodTo, long sales, BigDecimal revenue) {
        this.periodFrom = periodFrom;
        this.periodTo = periodTo;
        this.sales = sales;
        this.revenue = revenue;
        this.updatedAt = Instant.now();
    }
}
