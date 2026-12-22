package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One check in the agency: sent on to the client, or returned with a comment. The client never sees it. */
@Entity
@Table(name = "post_agency_check")
public class PostAgencyCheck extends TenantScopedEntity {

    public enum Decision {
        APPROVED,
        RETURNED
    }

    @Column(name = "post_id", nullable = false, updatable = false)
    private UUID postId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 16)
    private Decision decision;

    @Column(name = "comment", length = 2000)
    private String comment;

    @Column(name = "checked_by")
    private UUID checkedBy;

    @Column(name = "checked_by_name", length = 200)
    private String checkedByName;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    protected PostAgencyCheck() {
    }

    public PostAgencyCheck(UUID ownerId, UUID postId, Decision decision, String comment, UUID checkedBy,
                           String checkedByName, Instant checkedAt) {
        super(ownerId);
        this.postId = postId;
        this.decision = decision;
        this.comment = comment == null || comment.isBlank() ? null : comment.strip();
        this.checkedBy = checkedBy;
        this.checkedByName = checkedByName;
        this.checkedAt = checkedAt;
    }

    public UUID getPostId() {
        return postId;
    }

    public Decision getDecision() {
        return decision;
    }

    public String getComment() {
        return comment;
    }

    public UUID getCheckedBy() {
        return checkedBy;
    }

    public String getCheckedByName() {
        return checkedByName;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
