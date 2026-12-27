package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.BatchSize;

/**
 * FR-08. One planned publication for one client on one date.
 *
 * <p>{@code clientName} is denormalized from {@code Client.name} so the
 * dashboard's weekly strip can render without joining the clients module;
 * {@link ContentPlanService} refreshes it on every write, so the client's
 * current name is what a post carries.
 *
 * <p>{@code authorName} is denormalized the same way but deliberately is
 * <em>not</em> refreshed: the author is the member who created the post, and
 * that is a historical fact. Both author fields are null for posts written
 * before the column existed.
 */
@Entity
@Table(name = "post")
public class Post extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "client_name", nullable = false)
    private String clientName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PostType type;

    @Column(nullable = false)
    private String title;

    @Column(name = "scheduled_date", nullable = false)
    private LocalDate scheduledDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PostStatus status;

    /**
     * FR-08's 3-point effectiveness rating, null until the post is rated.
     * Only a {@link PostStatus#PUBLISHED} post carries one — see
     * {@link #rate} and {@link #updateStatus}.
     */
    @Column
    private Integer rating;

    /**
     * Free-form rich text about this post (#24) — HTML, and the only column in
     * this schema that holds markup. It is written by the browser's editor, so
     * it is untrusted input: everything that reaches this field has been
     * through {@link PostNoteSanitizer}, which is what makes storing HTML here
     * safe. Null when there is no note; an emptied editor normalizes to null
     * rather than to "&lt;p&gt;&lt;/p&gt;".
     */
    @Column(name = "note", columnDefinition = "text")
    private String note;

    /** The member who created the post; null for rows that predate the column. */
    @Column(name = "author_id")
    private UUID authorId;

    @Column(name = "author_name")
    private String authorName;

    /** Comma-separated {@link SocialPlatform} names; see {@link SocialPlatform#join}. */
    @Column(name = "platforms", nullable = false)
    private String platforms = SocialPlatform.INSTAGRAM.name();

    /**
     * The text the client reads in their cabinet: the caption as it will go
     * out. Plain text, unlike {@link #note}, which is the team's own brief and
     * is never shown to the client.
     */
    @Column(name = "caption", columnDefinition = "text")
    private String caption;

    /** The client's latest answer from their cabinet; null until they answer. */
    @Enumerated(EnumType.STRING)
    @Column(name = "client_decision")
    private ClientDecision clientDecision;

    /** What the client asked to change; null when they approved or said nothing. */
    @Column(name = "client_comment")
    private String clientComment;

    @Column(name = "client_decided_at")
    private Instant clientDecidedAt;

    @Column(name = "client_decided_by")
    private String clientDecidedBy;

    /** When it last went to the client for approval; null while it is not waiting for them. */
    @Column(name = "review_since")
    private Instant reviewSince;

    /**
     * Pictures and videos, read-only from here: {@link PostMediaService} adds
     * and removes rows on their own, and the rows go with the post
     * (ON DELETE CASCADE). Batched so a month of posts loads in a few queries.
     */
    @OneToMany(fetch = jakarta.persistence.FetchType.LAZY)
    @JoinColumn(name = "post_id", insertable = false, updatable = false)
    @OrderBy("position ASC, createdAt ASC")
    @BatchSize(size = 100)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private List<PostMedia> media = new ArrayList<>();

    protected Post() {
    }

    public Post(UUID ownerId, UUID clientId, String clientName, PostType type, String title,
                LocalDate scheduledDate, PostStatus status, UUID authorId, String authorName) {
        this(ownerId, clientId, clientName, type, title, scheduledDate, status, authorId, authorName, null);
    }

    public Post(UUID ownerId, UUID clientId, String clientName, PostType type, String title,
                LocalDate scheduledDate, PostStatus status, UUID authorId, String authorName, String note) {
        super(ownerId);
        this.clientId = clientId;
        this.clientName = clientName;
        this.type = type;
        this.title = title;
        this.scheduledDate = scheduledDate;
        this.status = status;
        this.reviewSince = status == PostStatus.REVIEW ? Instant.now() : null;
        this.authorId = authorId;
        this.authorName = authorName;
        this.note = note;
        this.platforms = SocialPlatform.join(SocialPlatform.defaultFor(type));
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public String getAuthorName() {
        return authorName;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getClientName() {
        return clientName;
    }

    public PostType getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public LocalDate getScheduledDate() {
        return scheduledDate;
    }

    public PostStatus getStatus() {
        return status;
    }

    public Integer getRating() {
        return rating;
    }

    public String getNote() {
        return note;
    }

    public List<SocialPlatform> getPlatforms() {
        List<SocialPlatform> stored = SocialPlatform.split(platforms);
        return stored.isEmpty() ? SocialPlatform.defaultFor(type) : stored;
    }

    /** Null or empty leaves the current networks as they are. */
    public void setPlatforms(List<SocialPlatform> platforms) {
        if (platforms != null && !platforms.isEmpty()) {
            this.platforms = SocialPlatform.join(platforms);
        }
    }

    public void moveTo(LocalDate scheduledDate) {
        this.scheduledDate = scheduledDate;
    }

    public void update(UUID clientId, String clientName, PostType type, String title, LocalDate scheduledDate,
                       PostStatus status, String note) {
        this.clientId = clientId;
        this.clientName = clientName;
        this.type = type;
        this.title = title;
        this.scheduledDate = scheduledDate;
        this.note = note;
        updateStatus(status);
    }

    /**
     * Moving a post out of PUBLISHED drops its rating. The rating means "this
     * published post performed like so" — FR-08's business rule feeds posts
     * rated ≥ 2 to the AI report generator as evidence of what worked — so a
     * rating left on a post that is back in progress would be evidence about
     * something that is no longer live.
     */
    public void updateStatus(PostStatus status) {
        if (status == PostStatus.REVIEW && this.status != PostStatus.REVIEW) {
            // Sent for approval again: the client answers this version afresh.
            this.clientDecision = null;
            this.clientComment = null;
            this.clientDecidedAt = null;
            this.clientDecidedBy = null;
            this.reviewSince = Instant.now();
        } else if (status != PostStatus.REVIEW) {
            this.reviewSince = null;
        }
        this.status = status;
        if (status != PostStatus.PUBLISHED) {
            this.rating = null;
        }
    }

    public String getCaption() {
        return caption;
    }

    /** Blank clears it: the caption is plain text, so whitespace alone means none. */
    public void setCaption(String caption) {
        this.caption = caption == null || caption.isBlank() ? null : caption.strip();
    }

    public ClientDecision getClientDecision() {
        return clientDecision;
    }

    public String getClientComment() {
        return clientComment;
    }

    public Instant getClientDecidedAt() {
        return clientDecidedAt;
    }

    /**
     * The client's answer from their cabinet. Approving moves the post to
     * READY, the team's own «готово до публікації»; asking for changes sends it
     * back to DRAFT, where the team picks it up and the client stops seeing it
     * until it is sent for approval again.
     */
    public Instant getReviewSince() {
        return reviewSince;
    }

    public String getClientDecidedBy() {
        return clientDecidedBy;
    }

    public void recordClientDecision(ClientDecision decision, String comment, Instant at) {
        recordClientDecision(decision, comment, at, null);
    }

    public void recordClientDecision(ClientDecision decision, String comment, Instant at, String by) {
        this.clientDecidedBy = by;
        this.clientDecision = decision;
        this.clientComment = comment == null || comment.isBlank() ? null : comment.strip();
        this.clientDecidedAt = at;
        updateStatus(decision == ClientDecision.APPROVED ? PostStatus.READY : PostStatus.DRAFT);
    }

    /** {@code null} clears the rating — the mockup's "скинути" affordance. */
    public void rate(Integer rating) {
        this.rating = rating;
    }

    public List<PostMedia> getMedia() {
        return media;
    }
}
