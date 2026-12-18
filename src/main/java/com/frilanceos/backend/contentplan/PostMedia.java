package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import com.frilanceos.backend.targets.CreativeKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A picture or video attached to a post. The bytes are stored under
 * {@code storageKey}, a random key; {@code originalName} is only shown and
 * never touches a path. {@code clientId} is kept so a client's files can be
 * found when the client is deleted for good.
 */
@Entity
@Table(name = "post_media")
public class PostMedia extends TenantScopedEntity {

    @Column(name = "post_id", nullable = false, updatable = false)
    private UUID postId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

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

    /** Order within the post: a carousel's slides go out in this order. */
    @Column(nullable = false)
    private int position;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PostMedia() {
    }

    public PostMedia(UUID ownerId, UUID postId, UUID clientId, CreativeKind kind, String originalName,
                     String contentType, long sizeBytes, String storageKey, int position) {
        super(ownerId);
        this.postId = postId;
        this.clientId = clientId;
        this.kind = kind;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.position = position;
        this.createdAt = Instant.now();
    }

    public UUID getPostId() {
        return postId;
    }

    public UUID getClientId() {
        return clientId;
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

    public int getPosition() {
        return position;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
