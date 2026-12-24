package com.frilanceos.backend.portal;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import com.frilanceos.backend.contentplan.PostType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One person's private link to a client's cabinet. A client can have several
 * people (owner, administrator, manager…), each with their own link and their
 * own access: whether they approve posts, see ad results, see payments and send
 * requests. Whoever holds the token is that person, so it is long and random
 * (256 bits) and the agency can replace it or switch it off at any time.
 *
 * <p>The token is kept as is, not hashed, so the agency can copy the same
 * link again from the client card. What it guards is that one client's own
 * plan, which the agency's database holds in the clear anyway.
 */
@Entity
@Table(name = "client_portal_link")
public class ClientPortalLink extends TenantScopedEntity {

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "token", nullable = false)
    private String token;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "person_name")
    private String personName;

    @Enumerated(EnumType.STRING)
    @Column(name = "person_role", nullable = false)
    private PortalRole personRole = PortalRole.OWNER;

    @Column(name = "can_approve", nullable = false)
    private boolean canApprove = true;

    /** Comma-separated {@code PostType} names this person approves; null means every format. */
    @Column(name = "approve_types", length = 200)
    private String approveTypes;

    @Column(name = "see_ads", nullable = false)
    private boolean seeAds = true;

    @Column(name = "see_payments", nullable = false)
    private boolean seePayments = true;

    @Column(name = "can_request", nullable = false)
    private boolean canRequest = true;

    /** This person's Telegram chat for cabinet notices; null until they connect the bot. */
    @Column(name = "tg_chat_id")
    private Long telegramChatId;

    @Column(name = "tg_link_code", length = 64)
    private String telegramLinkCode;

    @Column(name = "tg_link_expires_at")
    private Instant telegramLinkExpiresAt;

    protected ClientPortalLink() {
    }

    public ClientPortalLink(UUID ownerId, UUID clientId, String token, Instant createdAt) {
        super(ownerId);
        this.clientId = clientId;
        this.token = token;
        this.createdAt = createdAt;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getToken() {
        return token;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getPersonName() {
        return personName;
    }

    public PortalRole getPersonRole() {
        return personRole;
    }

    public boolean canApprove() {
        return canApprove;
    }

    public boolean seesAds() {
        return seeAds;
    }

    public boolean seesPayments() {
        return seePayments;
    }

    public boolean canRequest() {
        return canRequest;
    }

    /** The formats this person approves; empty means every format. */
    public Set<PostType> getApproveTypes() {
        Set<PostType> types =
                EnumSet.noneOf(PostType.class);
        if (approveTypes != null) {
            for (String name : approveTypes.split(",")) {
                if (!name.isBlank()) {
                    types.add(PostType.valueOf(name.strip()));
                }
            }
        }
        return types;
    }

    /** May this person approve a post of this format? */
    public boolean canApprove(PostType type) {
        Set<PostType> types = getApproveTypes();
        return canApprove && (types.isEmpty() || types.contains(type));
    }

    public void setApproveTypes(Collection<PostType> types) {
        this.approveTypes = types == null || types.isEmpty()
                || types.size() == PostType.values().length
                ? null
                : types.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
    }

    public void describe(String name, PortalRole role, boolean approve, boolean ads, boolean payments,
                         boolean request) {
        this.personName = name;
        this.personRole = role;
        this.canApprove = approve;
        this.seeAds = ads;
        this.seePayments = payments;
        this.canRequest = request;
    }

    /**
     * A new address for the same person: the old one stops working at once. Telegram is cut off
     * too, since notices carry the address and whoever connected through the old one may be gone.
     */
    public void renew(String newToken, Instant at) {
        this.token = newToken;
        this.createdAt = at;
        disconnectTelegram();
    }

    public Long getTelegramChatId() {
        return telegramChatId;
    }

    public String getTelegramLinkCode() {
        return telegramLinkCode;
    }

    public Instant getTelegramLinkExpiresAt() {
        return telegramLinkExpiresAt;
    }

    public void startTelegramLink(String code, Instant expiresAt) {
        this.telegramLinkCode = code;
        this.telegramLinkExpiresAt = expiresAt;
    }

    public void connectTelegram(long chatId) {
        this.telegramChatId = chatId;
        this.telegramLinkCode = null;
        this.telegramLinkExpiresAt = null;
    }

    public void disconnectTelegram() {
        this.telegramChatId = null;
        this.telegramLinkCode = null;
        this.telegramLinkExpiresAt = null;
    }
}
