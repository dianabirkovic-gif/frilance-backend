package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One ad campaign of one client. {@code clientName} is denormalized and
 * refreshed on write; the author is a historical fact and is not.
 */
@Entity
@Table(name = "target_campaign")
public class TargetCampaign extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CampaignPlatform platform;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CampaignStatus status;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    /** Planned budget; null when none was set. Spend is what the daily stats add up to. */
    @Column
    private BigDecimal budget;

    /** The library funnel this campaign follows; null when none was picked. */
    @Column(name = "funnel_key")
    private String funnelKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "funnel_outcome")
    private FunnelOutcome funnelOutcome;

    @Column(name = "funnel_note")
    private String funnelNote;

    /** The dates the ads ran when the funnel was judged; both null when there is no verdict. */
    @Column(name = "funnel_from")
    private LocalDate funnelFrom;

    @Column(name = "funnel_to")
    private LocalDate funnelTo;

    /** Set when the campaign comes from Meta; its numbers are then imported, not typed in. */
    @Column(name = "meta_campaign_id", length = 40)
    private String metaCampaignId;

    @Column(name = "author_id", updatable = false)
    private UUID authorId;

    @Column(name = "author_name", updatable = false)
    private String authorName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TargetCampaign() {
    }

    public TargetCampaign(UUID ownerId, UUID clientId, String clientName, String name, CampaignPlatform platform,
                          CampaignStatus status, LocalDate startDate, LocalDate endDate, BigDecimal budget,
                          UUID authorId, String authorName) {
        super(ownerId);
        this.clientId = clientId;
        this.clientName = clientName;
        this.name = name;
        this.platform = platform;
        this.status = status;
        this.startDate = startDate;
        this.endDate = endDate;
        this.budget = budget;
        this.authorId = authorId;
        this.authorName = authorName;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getMetaCampaignId() {
        return metaCampaignId;
    }

    public void setMetaCampaignId(String metaCampaignId) {
        this.metaCampaignId = metaCampaignId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getClientName() {
        return clientName;
    }

    public String getName() {
        return name;
    }

    public CampaignPlatform getPlatform() {
        return platform;
    }

    public CampaignStatus getStatus() {
        return status;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public BigDecimal getBudget() {
        return budget;
    }

    public String getFunnelKey() {
        return funnelKey;
    }

    public FunnelOutcome getFunnelOutcome() {
        return funnelOutcome;
    }

    public String getFunnelNote() {
        return funnelNote;
    }

    public LocalDate getFunnelFrom() {
        return funnelFrom;
    }

    public LocalDate getFunnelTo() {
        return funnelTo;
    }

    /**
     * The funnel, its outcome and the dates the ads ran when it was judged. A
     * campaign without a funnel has no outcome either, and without an outcome
     * there is no period to keep.
     */
    public void setFunnel(String funnelKey, FunnelOutcome funnelOutcome, String funnelNote,
                          LocalDate funnelFrom, LocalDate funnelTo) {
        this.funnelKey = funnelKey;
        this.funnelOutcome = funnelKey == null ? null : funnelOutcome;
        this.funnelNote = funnelKey == null ? null : funnelNote;
        boolean judged = this.funnelOutcome != null;
        this.funnelFrom = judged ? funnelFrom : null;
        this.funnelTo = judged ? funnelTo : null;
        this.updatedAt = Instant.now();
    }

    public void update(UUID clientId, String clientName, String name, CampaignPlatform platform,
                       CampaignStatus status, LocalDate startDate, LocalDate endDate, BigDecimal budget) {
        this.clientId = clientId;
        this.clientName = clientName;
        this.name = name;
        this.platform = platform;
        this.status = status;
        this.startDate = startDate;
        this.endDate = endDate;
        this.budget = budget;
        this.updatedAt = Instant.now();
    }
}
