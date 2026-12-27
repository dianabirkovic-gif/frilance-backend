package com.frilanceos.backend.clientwork;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * «Новий запит»: something a client asked for from their cabinet, like an urgent hiring banner.
 * It lands with the team as a task, so it doesn't get lost in a chat.
 */
@Entity
@Table(name = "client_request")
public class ClientRequest extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(nullable = false, updatable = false)
    private String title;

    @Column(updatable = false)
    private String details;

    @Column(nullable = false, updatable = false)
    private boolean urgent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClientRequestStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "done_at")
    private Instant doneAt;

    /** Who on the client's side sent it, when the cabinet knows. */
    @Column(name = "requested_by")
    private String requestedBy;

    protected ClientRequest() {
    }

    public ClientRequest(UUID ownerId, UUID clientId, String title, String details, boolean urgent, Instant createdAt) {
        super(ownerId);
        this.clientId = clientId;
        this.title = title;
        this.details = details;
        this.urgent = urgent;
        this.status = ClientRequestStatus.NEW;
        this.createdAt = createdAt;
    }

    /** The cabinet link that sent it; null for older requests. */
    @Column(name = "requested_by_link")
    private UUID requestedByLink;

    public void requestedByLink(UUID linkId) {
        this.requestedByLink = linkId;
    }

    public UUID getRequestedByLink() {
        return requestedByLink;
    }

    public void requestedBy(String who) {
        this.requestedBy = who;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    @jakarta.persistence.Column(name = "reply")
    private String reply;

    @jakarta.persistence.Column(name = "replied_at")
    private Instant repliedAt;

    public String getReply() {
        return reply;
    }

    public Instant getRepliedAt() {
        return repliedAt;
    }

    /** The team's answer to the client; returns whether it changed. */
    public boolean answer(String text, Instant now) {
        String clean = text == null || text.isBlank() ? null : text.strip();
        if (java.util.Objects.equals(clean, reply)) {
            return false;
        }
        this.reply = clean;
        this.repliedAt = clean == null ? null : now;
        return clean != null;
    }

    public void moveTo(ClientRequestStatus status, Instant now) {
        this.status = status;
        this.doneAt = status == ClientRequestStatus.DONE ? now : null;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getTitle() {
        return title;
    }

    public String getDetails() {
        return details;
    }

    public boolean isUrgent() {
        return urgent;
    }

    public ClientRequestStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDoneAt() {
        return doneAt;
    }
}
