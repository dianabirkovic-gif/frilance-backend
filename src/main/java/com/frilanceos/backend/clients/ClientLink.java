package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A named link on a client card's «Файли»: a brief, a Google Photos album, a Canva design. The
 * thing itself stays where it lives; only its name and address are kept here.
 */
@Entity
@Table(name = "client_link")
public class ClientLink extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String url;

    @Column(name = "added_by_id", nullable = false, updatable = false)
    private UUID addedById;

    @Column(name = "added_by_name", nullable = false)
    private String addedByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ClientLink() {
    }

    public ClientLink(UUID ownerId, UUID clientId, String title, String url, UUID addedById, String addedByName) {
        super(ownerId);
        this.clientId = clientId;
        this.title = title;
        this.url = url;
        this.addedById = addedById;
        this.addedByName = addedByName;
        this.createdAt = Instant.now();
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public UUID getAddedById() {
        return addedById;
    }

    public String getAddedByName() {
        return addedByName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
