package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One member staffed on one client — FR-05's "прикріплений спеціаліст", now a
 * set rather than the single {@code Client.assigneeId} it replaced (V13).
 *
 * <p>A plain entity with a surrogate id rather than a composite key: it is a
 * {@link TenantScopedEntity} like every other row here, so it inherits the
 * {@code ownerId} that every query must filter by, and the (client, user)
 * pair is protected by a unique constraint instead of a compound {@code @Id}.
 *
 * <p>Rows are managed as a whole set per client — see
 * {@code ClientService#replaceAssignees} — so there is no update path, only
 * delete-all-then-insert. A client's staffing is small enough that diffing it
 * would be more code than it saves.
 */
@Entity
@Table(name = "client_assignee")
public class ClientAssignee extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    protected ClientAssignee() {
    }

    public ClientAssignee(UUID ownerId, UUID clientId, UUID userId) {
        super(ownerId);
        this.clientId = clientId;
        this.userId = userId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID getUserId() {
        return userId;
    }
}
