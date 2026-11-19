package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An uploaded ad creative (image or video). The bytes are stored under
 * {@code storageKey}, a random UUID; {@code originalName} is what the user
 * called the file and never touches a path.
 */
@Entity
@Table(name = "target_creative")
public class TargetCreative extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    /** The campaign it runs in; null when not tied to one. */
    @Column(name = "campaign_id")
    private UUID campaignId;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private CreativeKind kind;

    @Column(name = "original_name", nullable = false, updatable = false)
    private String originalName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;

    @Column(name = "uploaded_by_id", updatable = false)
    private UUID uploadedById;

    @Column(name = "uploaded_by_name", updatable = false)
    private String uploadedByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TargetCreative() {
    }

    public TargetCreative(UUID ownerId, UUID clientId, UUID campaignId, String name, CreativeKind kind,
                          String originalName, String contentType, long sizeBytes, String storageKey,
                          UUID uploadedById, String uploadedByName) {
        super(ownerId);
        this.clientId = clientId;
        this.campaignId = campaignId;
        this.name = name;
        this.kind = kind;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.uploadedById = uploadedById;
        this.uploadedByName = uploadedByName;
        this.createdAt = Instant.now();
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID getCampaignId() {
        return campaignId;
    }

    public String getName() {
        return name;
    }

    public CreativeKind getKind() {
        return kind;
    }

    public String getOriginalName() {
        return originalName;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public UUID getUploadedById() {
        return uploadedById;
    }

    public String getUploadedByName() {
        return uploadedByName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void rename(String name, UUID campaignId) {
        this.name = name;
        this.campaignId = campaignId;
    }
}
