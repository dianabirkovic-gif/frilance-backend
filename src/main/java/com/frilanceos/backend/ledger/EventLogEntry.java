package com.frilanceos.backend.ledger;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The dashboard's "Реєстр подій" (event ledger) — an append-only feed of
 * things that happened across modules. Today this is written to directly by
 * seed data; once other modules exist, each should append here (invoice
 * paid, post published, client added, budget spent) rather than the
 * dashboard reconstructing history from other tables at read time.
 */
@Entity
@Table(name = "event_log_entry")
public class EventLogEntry extends TenantScopedEntity {

    /** Null for events not tied to a specific client (the dashboard's generic feed). */
    @Column(name = "client_id")
    private UUID clientId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "actor_initials", nullable = false)
    private String actorInitials;

    @Column(name = "actor_name", nullable = false)
    private String actorName;

    @Column(nullable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EventTag tag;

    /** Null when the event has no monetary amount (e.g. a published post). */
    @Column(precision = 14, scale = 2)
    private BigDecimal amount;

    /** For an EVENT added by hand: what kind of event. Null for everything the app writes itself. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private EventKind kind;

    /** For an EVENT added by hand: the account that added it, who may delete it along with the owner. */
    @Column(name = "created_by")
    private UUID createdBy;

    /** When the hour-before Telegram reminder went out; null until then (and for events the app writes). */
    @Column(name = "reminded_at")
    private Instant remindedAt;

    /** For an EVENT with a client: shown in that client's cabinet («Найближчі зустрічі») and reminded to them. */
    @Column(name = "show_to_client", nullable = false)
    private boolean showToClient;

    /** For an EVENT: where to join (Zoom, Google Meet…); http(s) only. Null when none was given. */
    @Column(name = "meeting_url", length = 500)
    private String meetingUrl;

    protected EventLogEntry() {
    }

    /** An event someone on the team adds by hand. */
    public static EventLogEntry manual(UUID ownerId, UUID clientId, Instant startsAt, String actorInitials,
                                       String actorName, String title, EventKind kind, UUID createdBy) {
        EventLogEntry entry = new EventLogEntry(ownerId, clientId, startsAt, actorInitials, actorName, title,
                EventTag.EVENT, null);
        entry.kind = kind;
        entry.createdBy = createdBy;
        return entry;
    }

    /** What the client sees of it, for an event tied to a client. */
    public EventLogEntry forClient(boolean show, String url) {
        this.showToClient = show && clientId != null;
        this.meetingUrl = url;
        return this;
    }

    public EventLogEntry(UUID ownerId, UUID clientId, Instant occurredAt, String actorInitials, String actorName,
                          String description, EventTag tag, BigDecimal amount) {
        super(ownerId);
        this.clientId = clientId;
        this.occurredAt = occurredAt;
        this.actorInitials = actorInitials;
        this.actorName = actorName;
        this.description = description;
        this.tag = tag;
        this.amount = amount;
    }

    public UUID getClientId() {
        return clientId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getActorInitials() {
        return actorInitials;
    }

    public String getActorName() {
        return actorName;
    }

    public String getDescription() {
        return description;
    }

    public EventTag getTag() {
        return tag;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public EventKind getKind() {
        return kind;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public boolean isShowToClient() {
        return showToClient;
    }

    public String getMeetingUrl() {
        return meetingUrl;
    }

    public Instant getRemindedAt() {
        return remindedAt;
    }

    public void markReminded(Instant at) {
        this.remindedAt = at;
    }
}
