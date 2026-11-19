package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Metadata of a file uploaded to a client card. The bytes are in
 * {@code FileStorage} under {@code storageKey}; {@code originalName} is only
 * ever displayed and offered back as the download's filename.
 */
@Entity
@Table(name = "client_file")
public class ClientFile extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "uploaded_by_id", nullable = false, updatable = false)
    private UUID uploadedById;

    @Column(name = "uploaded_by_name", nullable = false)
    private String uploadedByName;

    @Column(name = "original_name", nullable = false)
    private String originalName;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ClientFile() {
    }

    public ClientFile(UUID ownerId, UUID clientId, UUID uploadedById, String uploadedByName, String originalName,
                       String contentType, long sizeBytes, String storageKey) {
        super(ownerId);
        this.clientId = clientId;
        this.uploadedById = uploadedById;
        this.uploadedByName = uploadedByName;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.createdAt = Instant.now();
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID getUploadedById() {
        return uploadedById;
    }

    public String getUploadedByName() {
        return uploadedByName;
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

    public Instant getCreatedAt() {
        return createdAt;
    }
}
