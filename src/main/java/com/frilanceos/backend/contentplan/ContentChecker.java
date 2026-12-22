package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.UUID;

/** In an agency: this person checks this format before it goes to the client. */
@Entity
@Table(name = "content_checker")
public class ContentChecker extends TenantScopedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "post_type", nullable = false, length = 16)
    private PostType postType;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    protected ContentChecker() {
    }

    public ContentChecker(UUID ownerId, PostType postType, UUID userId) {
        super(ownerId);
        this.postType = postType;
        this.userId = userId;
    }

    public PostType getPostType() {
        return postType;
    }

    public UUID getUserId() {
        return userId;
    }
}
