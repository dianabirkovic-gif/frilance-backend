package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A note on a client card. Shared: everyone who can see the client reads it
 * (see {@code ClientNoteService}). {@code authorName} is denormalized so the
 * note keeps its signature after the author's account is revoked.
 */
@Entity
@Table(name = "client_note")
public class ClientNote extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "author_id", nullable = false, updatable = false)
    private UUID authorId;

    @Column(name = "author_name", nullable = false)
    private String authorName;

    @Column(nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ClientNote() {
    }

    public ClientNote(UUID ownerId, UUID clientId, UUID authorId, String authorName, String body) {
        super(ownerId);
        this.clientId = clientId;
        this.authorId = authorId;
        this.authorName = authorName;
        this.body = body;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public String getAuthorName() {
        return authorName;
    }

    public String getBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void edit(String body) {
        this.body = body;
        this.updatedAt = Instant.now();
    }
}
