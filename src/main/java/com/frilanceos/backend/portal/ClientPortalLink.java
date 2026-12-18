package com.frilanceos.backend.portal;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * The private link that opens one client's cabinet. Whoever holds the token
 * sees that client's plan and ad results and can answer posts sent for
 * approval, so it is long and random (256 bits) and the agency can replace it
 * or switch it off at any time. One link per client.
 *
 * <p>The token is kept as is, not hashed, so the agency can copy the same
 * link again from the client card. What it guards is that one client's own
 * plan, which the agency's database holds in the clear anyway.
 */
@Entity
@Table(name = "client_portal_link")
public class ClientPortalLink extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "token", nullable = false, updatable = false)
    private String token;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ClientPortalLink() {
    }

    public ClientPortalLink(UUID ownerId, UUID clientId, String token, Instant createdAt) {
        super(ownerId);
        this.clientId = clientId;
        this.token = token;
        this.createdAt = createdAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getToken() {
        return token;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
