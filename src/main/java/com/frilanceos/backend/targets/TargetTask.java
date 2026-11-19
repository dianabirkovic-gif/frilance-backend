package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One task of the targetologist on one client. {@code clientName} is
 * denormalized and refreshed on every write; the author fields are a historical
 * fact and are not (same split as {@code Post}).
 */
@Entity
@Table(name = "target_task")
public class TargetTask extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TargetTaskKind kind;

    @Column(nullable = false)
    private String title;

    @Column
    private String description;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TargetTaskStatus status;

    @Column(name = "author_id", updatable = false)
    private UUID authorId;

    @Column(name = "author_name", updatable = false)
    private String authorName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TargetTask() {
    }

    public TargetTask(UUID ownerId, UUID clientId, String clientName, TargetTaskKind kind, String title,
                      String description, LocalDate dueDate, TargetTaskStatus status, UUID authorId,
                      String authorName) {
        super(ownerId);
        this.clientId = clientId;
        this.clientName = clientName;
        this.kind = kind;
        this.title = title;
        this.description = description;
        this.dueDate = dueDate;
        this.status = status;
        this.authorId = authorId;
        this.authorName = authorName;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getClientName() {
        return clientName;
    }

    public TargetTaskKind getKind() {
        return kind;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public TargetTaskStatus getStatus() {
        return status;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public String getAuthorName() {
        return authorName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Overdue: still open and past its due date. A task with no due date is never overdue. */
    public boolean isOverdue(LocalDate today) {
        return status != TargetTaskStatus.DONE && dueDate != null && dueDate.isBefore(today);
    }

    public void update(UUID clientId, String clientName, TargetTaskKind kind, String title, String description,
                       LocalDate dueDate, TargetTaskStatus status) {
        this.clientId = clientId;
        this.clientName = clientName;
        this.kind = kind;
        this.title = title;
        this.description = description;
        this.dueDate = dueDate;
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public void updateStatus(TargetTaskStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }
}
