package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One ticked item of one client's month: the row exists while the item is done. */
@Entity
@Table(name = "client_month_mark")
public class ClientMonthMark extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "cycle_start", nullable = false, updatable = false)
    private LocalDate cycleStart;

    @Column(name = "item_key", nullable = false, updatable = false)
    private String itemKey;

    @Column(name = "done_by_name")
    private String doneByName;

    @Column(name = "done_at", nullable = false)
    private Instant doneAt;

    protected ClientMonthMark() {
    }

    public ClientMonthMark(UUID ownerId, UUID clientId, LocalDate cycleStart, String itemKey, String doneByName) {
        super(ownerId);
        this.clientId = clientId;
        this.cycleStart = cycleStart;
        this.itemKey = itemKey;
        this.doneByName = doneByName;
        this.doneAt = Instant.now();
    }

    public UUID getClientId() {
        return clientId;
    }

    public LocalDate getCycleStart() {
        return cycleStart;
    }

    public String getItemKey() {
        return itemKey;
    }

    public String getDoneByName() {
        return doneByName;
    }
}
