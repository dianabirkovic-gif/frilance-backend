package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One answer from the client's cabinet on a post: approved or changes asked, by whom, when. */
@Entity
@Table(name = "post_client_decision")
public class PostClientDecision extends TenantScopedEntity {

    @Column(name = "post_id", nullable = false, updatable = false)
    private UUID postId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 32)
    private ClientDecision decision;

    @Column(name = "comment", length = 2000)
    private String comment;

    /** «Олена, власник»; null when the link has no name. */
    @Column(name = "decided_by", length = 200)
    private String decidedBy;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    protected PostClientDecision() {
    }

    public PostClientDecision(UUID ownerId, UUID postId, ClientDecision decision, String comment, String decidedBy,
                              Instant decidedAt) {
        super(ownerId);
        this.postId = postId;
        this.decision = decision;
        this.comment = comment == null || comment.isBlank() ? null : comment.strip();
        this.decidedBy = decidedBy;
        this.decidedAt = decidedAt;
    }

    public UUID getPostId() {
        return postId;
    }

    public ClientDecision getDecision() {
        return decision;
    }

    public String getComment() {
        return comment;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }
}
