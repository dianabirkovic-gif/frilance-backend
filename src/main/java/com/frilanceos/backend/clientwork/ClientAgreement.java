package com.frilanceos.backend.clientwork;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * «Домовленості»: what the agency and the client agreed on (what, how often, by when), written by
 * the agency and shown read-only in the client's cabinet, so a dispute has something to point at.
 */
@Entity
@Table(name = "client_agreement")
public class ClientAgreement extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(nullable = false)
    private String text;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ClientAgreement() {
    }

    public ClientAgreement(UUID ownerId, UUID clientId, String text, Instant updatedAt) {
        super(ownerId);
        this.clientId = clientId;
        this.text = text;
        this.updatedAt = updatedAt;
    }

    public void rewrite(String text, Instant updatedAt) {
        this.text = text;
        this.updatedAt = updatedAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getText() {
        return text;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
