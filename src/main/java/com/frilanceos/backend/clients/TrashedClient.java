package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A client as the trash sees it: the same {@code client} table as {@link Client}, but without
 * {@code Client}'s "not deleted" filter, and with only what the trash needs. Kept separate so
 * the one place that may read deleted clients cannot leak them into any other query, and so the
 * rest of the app never has to know the trash exists.
 *
 * <p>Restoring is clearing {@code deletedAt}; purging is deleting the row, which the database
 * cascades to the client's campaigns, notes, files, tasks and staffing.
 */
@Entity
@Table(name = "client")
public class TrashedClient extends TenantScopedEntity {

    @Column(nullable = false, insertable = false, updatable = false)
    private String name;

    @Column(insertable = false, updatable = false)
    private String niche;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by_id")
    private UUID deletedById;

    @Column(name = "deleted_by_name")
    private String deletedByName;

    protected TrashedClient() {
    }

    public String getName() {
        return name;
    }

    public String getNiche() {
        return niche;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public String getDeletedByName() {
        return deletedByName;
    }

    /** Back among the living, exactly as it was. */
    public void restore() {
        this.deletedAt = null;
        this.deletedById = null;
        this.deletedByName = null;
    }
}
