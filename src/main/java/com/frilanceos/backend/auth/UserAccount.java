package com.frilanceos.backend.auth;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyEnumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A login identity. Not a {@link com.frilanceos.backend.common.tenant.TenantScopedEntity}
 * itself — it defines the tenant boundary for everything else rather than
 * living inside one.
 */
@Entity
@Table(name = "user_account")
public class UserAccount {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode", nullable = false)
    private WorkMode workMode;

    /**
     * Null for an OWNER or FREELANCER (they are their own tenant); set to the
     * owning agency's owner id for PROJECT_MANAGER / SMM / TARGETOLOGIST.
     */
    @Column(name = "agency_owner_id")
    private UUID agencyOwnerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private UserStatus status;

    /**
     * BCrypt hash of the one-time secret {@code TeamService#invite} generates
     * and returns to the owner (never persisted or transmitted in plaintext,
     * mirroring {@code passwordHash}). Null once the account is ACTIVE — see
     * {@link #activate}. Required, alongside the email, to claim an invite
     * ({@code AuthService#claimInvite}) — an email address is guessable and
     * gets relayed out of band, so it proves nothing on its own.
     */
    @Column(name = "invite_token_hash")
    private String inviteTokenHash;

    /**
     * Per-section grants set by the agency owner (requirement #10) — the
     * whole of what an invited PM/SMM/Targetolog may do, since
     * {@link RoleAccessPolicy} no longer decides section access for them.
     * Read on every access check, and never more than five rows, so it is
     * fetched eagerly rather than risking a lazy load outside a transaction
     * in the DTO mapping.
     *
     * <p>Left empty for an OWNER/FREELANCER: they are their own tenant and
     * get {@code MemberAccess.uniform(FULL)} by construction — see
     * {@code AccessService#accessFor}.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "member_access", joinColumns = @JoinColumn(name = "user_id"))
    @MapKeyEnumerated(EnumType.STRING)
    @MapKeyColumn(name = "section")
    @Enumerated(EnumType.STRING)
    @Column(name = "level", nullable = false)
    private Map<AppSection, AccessLevel> access = new EnumMap<>(AppSection.class);

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * Sections this tenant has switched off for everyone in it — only ever
     * read from the tenant owner's own row (OWNER or FREELANCER). Comma-separated
     * {@link AppSection} names; empty means everything is on.
     */
    @Column(name = "disabled_sections", nullable = false)
    private String disabledSections = "";

    /** How a client pays this tenant — shown in the client cabinet and the reminder mail. Owner's row only. */
    @Column(name = "payment_details", length = 2000)
    private String paymentDetails;

    /** The owner's morning mail about unpaid client invoices. */
    @Column(name = "payment_reminder_emails", nullable = false)
    private boolean paymentReminderEmails = true;

    /** The Telegram chat this person's notifications go to, once they connected the bot. */
    @Column(name = "telegram_chat_id")
    private Long telegramChatId;

    /** One-time code from «Підключити Telegram», sent back by the bot's /start. */
    @Column(name = "telegram_link_code", length = 64)
    private String telegramLinkCode;

    @Column(name = "telegram_link_expires_at")
    private Instant telegramLinkExpiresAt;

    /** After /feedback in the bot, the next message is this person's review until this time. */
    @Column(name = "telegram_feedback_until")
    private Instant telegramFeedbackUntil;

    /** The 9:00 plan of the day in Telegram. */
    @Column(name = "tg_morning_plan", nullable = false)
    private boolean tgMorningPlan = true;

    /** A Telegram reminder an hour before an event. */
    @Column(name = "tg_event_reminders", nullable = false)
    private boolean tgEventReminders = true;

    /** «Перші кроки» on the home screen was closed. */
    @Column(name = "first_steps_hidden", nullable = false)
    private boolean firstStepsHidden;

    /** This person's order of the blocks on «Огляд», comma-separated keys; null for the default. */
    @Column(name = "dashboard_order", length = 300)
    private String dashboardOrder;

    /** How many clients this person can handle; the team load is measured against it. Null: not set. */
    @Column(name = "client_norm")
    private Integer clientNorm;

    /** Owner's row only: FOP2, FOP3, FOP3_VAT or OTHER for the tax helper; null until chosen. */
    @Column(name = "tax_status", length = 20)
    private String taxStatus;

    @Column(name = "tax_schedule", length = 20)
    private String taxSchedule;

    /** «Перевірка в агенції» before the client sees content. Agency owner's row only; on by default. */
    @Column(name = "content_check", nullable = false)
    private boolean contentCheck = true;

    /** The owner's 9:00 notice about client payments in Telegram. Owner's row only. */
    @Column(name = "tg_payments", nullable = false)
    private boolean tgPayments = true;

    /** Owner's row only: Telegram notices about every client (true) or only those she is staffed on. */
    @Column(name = "tg_all_clients", nullable = false)
    private boolean tgAllClients = true;

    /** Owner's row only: Telegram notices about what the team does with posts. */
    @Column(name = "tg_team_activity", nullable = false)
    private boolean tgTeamActivity = true;

    /** When the person deleted the account; the purge runs 30 days later. Null for a live account. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** The address they signed in with, kept only until the purge (see {@link #markDeleted}). */
    @Column(name = "deleted_email")
    private String deletedEmail;

    protected UserAccount() {
    }

    public UserAccount(String email, String passwordHash, String fullName, Role role, WorkMode workMode,
                        UUID agencyOwnerId) {
        this(email, passwordHash, fullName, role, workMode, agencyOwnerId, UserStatus.ACTIVE, null,
                RoleAccessPolicy.defaultAccessFor(role));
    }

    public UserAccount(String email, String passwordHash, String fullName, Role role, WorkMode workMode,
                        UUID agencyOwnerId, UserStatus status, String inviteTokenHash, MemberAccess access) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.role = role;
        this.workMode = workMode;
        this.agencyOwnerId = agencyOwnerId;
        this.status = status;
        this.inviteTokenHash = inviteTokenHash;
        this.access = new EnumMap<>(access.levels());
        this.createdAt = Instant.now();
    }

    /** The tenant/isolation key described in {@code TenantContext} — see its Javadoc. */
    public UUID tenantId() {
        return agencyOwnerId != null ? agencyOwnerId : id;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getFullName() {
        return fullName;
    }

    public Role getRole() {
        return role;
    }

    public WorkMode getWorkMode() {
        return workMode;
    }

    public UUID getAgencyOwnerId() {
        return agencyOwnerId;
    }

    public UserStatus getStatus() {
        return status;
    }

    public String getInviteTokenHash() {
        return inviteTokenHash;
    }

    public MemberAccess getAccess() {
        return new MemberAccess(access);
    }

    public Set<AppSection> getDisabledSections() {
        Set<AppSection> sections = EnumSet.noneOf(AppSection.class);
        if (disabledSections == null || disabledSections.isBlank()) {
            return sections;
        }
        for (String part : disabledSections.split(",")) {
            for (AppSection section : AppSection.values()) {
                if (section.name().equals(part.trim())) {
                    sections.add(section);
                }
            }
        }
        return sections;
    }

    public void setDisabledSections(Set<AppSection> sections) {
        StringBuilder joined = new StringBuilder();
        if (sections != null) {
            for (AppSection section : EnumSet.copyOf(sections.isEmpty()
                    ? EnumSet.noneOf(AppSection.class) : sections)) {
                if (!joined.isEmpty()) {
                    joined.append(',');
                }
                joined.append(section.name());
            }
        }
        this.disabledSections = joined.toString();
    }

    public String getPaymentDetails() {
        return paymentDetails;
    }

    public boolean isPaymentReminderEmails() {
        return paymentReminderEmails;
    }

    public void updatePaymentSettings(String paymentDetails, boolean paymentReminderEmails) {
        this.paymentDetails = paymentDetails;
        this.paymentReminderEmails = paymentReminderEmails;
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

    public Instant getTelegramFeedbackUntil() {
        return telegramFeedbackUntil;
    }

    public void awaitTelegramFeedback(Instant until) {
        this.telegramFeedbackUntil = until;
    }

    public boolean isFirstStepsHidden() {
        return firstStepsHidden;
    }

    public String getTaxStatus() {
        return taxStatus;
    }

    public void setTaxStatus(String taxStatus) {
        this.taxStatus = taxStatus;
    }

    public String getTaxSchedule() {
        return taxSchedule;
    }

    public void setTaxSchedule(String taxSchedule) {
        this.taxSchedule = taxSchedule;
    }

    public Integer getClientNorm() {
        return clientNorm;
    }

    public void setClientNorm(Integer norm) {
        this.clientNorm = norm;
    }

    public String getDashboardOrder() {
        return dashboardOrder;
    }

    public void setDashboardOrder(String order) {
        this.dashboardOrder = order;
    }

    public void hideFirstSteps() {
        this.firstStepsHidden = true;
    }

    public boolean isContentCheck() {
        return contentCheck;
    }

    public void setContentCheck(boolean contentCheck) {
        this.contentCheck = contentCheck;
    }

    public boolean isTgMorningPlan() {
        return tgMorningPlan;
    }

    public boolean isTgEventReminders() {
        return tgEventReminders;
    }

    public boolean isTgPayments() {
        return tgPayments;
    }

    public boolean isTgAllClients() {
        return tgAllClients;
    }

    public void updateTelegramNotices(boolean morningPlan, boolean eventReminders, boolean payments) {
        this.tgMorningPlan = morningPlan;
        this.tgEventReminders = eventReminders;
        this.tgPayments = payments;
    }

    public void setTgAllClients(boolean allClients) {
        this.tgAllClients = allClients;
    }

    public boolean isTgTeamActivity() {
        return tgTeamActivity;
    }

    public void setTgTeamActivity(boolean teamActivity) {
        this.tgTeamActivity = teamActivity;
    }

    public void disconnectTelegram() {
        this.telegramChatId = null;
        this.telegramLinkCode = null;
        this.telegramLinkExpiresAt = null;
        this.telegramFeedbackUntil = null;
    }

    /** Owner-only, via {@code TeamService#updateAccess} — replaces the whole matrix, not one section. */
    public void replaceAccess(MemberAccess replacement) {
        access.clear();
        access.putAll(replacement.levels());
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Called by {@code AuthService#claimInvite} — sets a real password, flips the account to ACTIVE, and burns the invite token so it can't be reused. */
    /** Password reset (see {@code PasswordResetService}); the account's status is left as it is. */
    public void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    /** Owner removed this member from the team: no sign-in, no Telegram notices. */
    public void deactivate() {
        this.status = UserStatus.DEACTIVATED;
        disconnectTelegram();
    }

    /** Owner gave a removed member their access back; password and section grants are as they were. */
    public void reactivate() {
        this.status = UserStatus.ACTIVE;
    }

    public void activate(String passwordHash) {
        this.passwordHash = passwordHash;
        this.status = UserStatus.ACTIVE;
        this.inviteTokenHash = null;
    }

    /**
     * «Видалити акаунт»: closed at once. The email column gets a placeholder so the address is
     * free for a new registration and can no longer sign in or reset a password; the real one
     * waits in {@code deleted_email} until the purge, in case the deletion was a mistake.
     */
    public void markDeleted(Instant now) {
        this.deletedEmail = email;
        this.email = "deleted-" + id + "@deleted.invalid";
        this.status = UserStatus.DELETED;
        this.deletedAt = now;
        this.paymentReminderEmails = false;
        this.inviteTokenHash = null;
        disconnectTelegram();
    }

    /**
     * The purge for a team member's account: posts, notes and finances of the agency keep
     * pointing at this row, so the row stays, with nothing left in it that says who they were.
     */
    public void anonymize() {
        this.deletedEmail = null;
        this.fullName = "—";
        this.passwordHash = "!deleted";
        this.paymentDetails = null;
        this.dashboardOrder = null;
        this.taxStatus = null;
        this.taxSchedule = null;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public String getDeletedEmail() {
        return deletedEmail;
    }
}
