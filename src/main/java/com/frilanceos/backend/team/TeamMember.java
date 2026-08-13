package com.frilanceos.backend.team;

import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * Read-model row for the dashboard's "team workload" panel. {@code loadPercent}
 * and {@code clientCount} are stored directly rather than derived from
 * {@code Client.assigneeId} counts — computing them live is future work for
 * the Team module (see FR-03/team package-info).
 */
@Entity
@Table(name = "team_member")
public class TeamMember extends TenantScopedEntity {

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "load_percent", nullable = false)
    private int loadPercent;

    @Column(name = "client_count", nullable = false)
    private int clientCount;

    /**
     * Links this workload row to the member's real login identity, for
     * members added through the Team invite flow (see {@code TeamService}).
     * Null for the pre-existing demo-seeded rows, which have no account.
     */
    @Column(name = "user_id")
    private UUID userId;

    protected TeamMember() {
    }

    public TeamMember(UUID ownerId, String name, Role role, int loadPercent, int clientCount) {
        this(ownerId, name, role, loadPercent, clientCount, null);
    }

    public TeamMember(UUID ownerId, String name, Role role, int loadPercent, int clientCount, UUID userId) {
        super(ownerId);
        this.name = name;
        this.role = role;
        this.loadPercent = loadPercent;
        this.clientCount = clientCount;
        this.userId = userId;
    }

    public String getName() {
        return name;
    }

    public Role getRole() {
        return role;
    }

    public int getLoadPercent() {
        return loadPercent;
    }

    public int getClientCount() {
        return clientCount;
    }

    public UUID getUserId() {
        return userId;
    }
}