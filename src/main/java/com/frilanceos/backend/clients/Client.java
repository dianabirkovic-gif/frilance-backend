package com.frilanceos.backend.clients;

import com.frilanceos.backend.common.tenant.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.SQLRestriction;

/**
 * FR-05: client/project cards.
 *
 * <p>{@link SQLRestriction} is what makes the trash safe: a client in the trash is invisible to
 * <em>every</em> query on this entity — lists, lookups by id, the visibility rules, the dashboard
 * — without each of them having to remember a {@code deletedAt} condition. The trash itself reads
 * the same rows through {@link TrashedClient}, which has no such filter.
 */
@Entity
@Table(name = "client")
@SQLRestriction("deleted_at IS NULL")
public class Client extends TenantScopedEntity {

    @Column(nullable = false)
    private String name;

    @Column
    private String niche;


    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClientStatus status;

    @Column(name = "tariff_plan")
    private String tariffPlan;

    /** When the client went to «Архів»; its posts and files are deleted 30 days later. */
    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "archive_warned_at")
    private Instant archiveWarnedAt;

    @Column(name = "archive_cleared_at")
    private Instant archiveClearedAt;

    @Column(name = "cooperation_start_date")
    private LocalDate cooperationStartDate;

    @Column(name = "service_cost", precision = 14, scale = 2)
    private BigDecimal serviceCost;

    @Column(name = "contact_name")
    private String contactName;

    @Column(name = "contact_role")
    private String contactRole;

    @Column(name = "contact_phone")
    private String contactPhone;

    @Column(name = "contact_email")
    private String contactEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClientStage stage;

    // The client's package: what the agency does each month, how the client pays, and the day of
    // the month their month starts on. The month's checklist is built from it (ClientMonthService).
    @Column(name = "pkg_smm", nullable = false)
    private boolean pkgSmm = true;

    @Column(name = "pkg_shoot", nullable = false)
    private boolean pkgShoot;

    @Column(name = "pkg_target", nullable = false)
    private boolean pkgTarget;

    @Column(name = "posts_per_month")
    private Integer postsPerMonth;

    @Column(name = "stories_per_month")
    private Integer storiesPerMonth;

    @Column(name = "reels_per_month")
    private Integer reelsPerMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_terms", nullable = false)
    private PaymentTerms paymentTerms = PaymentTerms.ADVANCE;

    @Column(name = "cycle_start_day", nullable = false)
    private int cycleStartDay = 1;

    /** When this client was moved to the trash; null for every client the app can see. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by_id")
    private UUID deletedById;

    @Column(name = "deleted_by_name")
    private String deletedByName;

    /** The client's Meta ad account («act_…»), for the daily import of ad numbers. */
    @Column(name = "meta_ad_account_id", length = 40)
    private String metaAdAccountId;

    /** The client's Instagram professional account id, for post and Reels numbers. */
    @Column(name = "instagram_account_id", length = 40)
    private String instagramAccountId;

    protected Client() {
    }

    public String getMetaAdAccountId() {
        return metaAdAccountId;
    }

    public String getInstagramAccountId() {
        return instagramAccountId;
    }

    public void setMetaLinks(String metaAdAccountId, String instagramAccountId) {
        this.metaAdAccountId = metaAdAccountId;
        this.instagramAccountId = instagramAccountId;
    }

    public Client(UUID ownerId, String name, String niche, ClientStatus status,
                  String tariffPlan, LocalDate cooperationStartDate, BigDecimal serviceCost,
                  String contactName, String contactRole, String contactPhone, String contactEmail,
                  ClientStage stage) {
        super(ownerId);
        this.name = name;
        this.niche = niche;
        changeStatus(status);
        this.tariffPlan = tariffPlan;
        this.cooperationStartDate = cooperationStartDate;
        this.serviceCost = serviceCost;
        this.contactName = contactName;
        this.contactRole = contactRole;
        this.contactPhone = contactPhone;
        this.contactEmail = contactEmail;
        this.stage = stage;
    }

    public String getName() {
        return name;
    }

    public String getNiche() {
        return niche;
    }


    public ClientStatus getStatus() {
        return status;
    }

    public String getTariffPlan() {
        return tariffPlan;
    }

    public LocalDate getCooperationStartDate() {
        return cooperationStartDate;
    }

    public BigDecimal getServiceCost() {
        return serviceCost;
    }

    public String getContactName() {
        return contactName;
    }

    public String getContactRole() {
        return contactRole;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public String getContactEmail() {
        return contactEmail;
    }

    public ClientStage getStage() {
        return stage;
    }

    public void update(String name, String niche, ClientStatus status, String tariffPlan,
                        LocalDate cooperationStartDate, BigDecimal serviceCost, String contactName,
                        String contactRole, String contactPhone, String contactEmail, ClientStage stage) {
        this.name = name;
        this.niche = niche;
        changeStatus(status);
        this.tariffPlan = tariffPlan;
        this.cooperationStartDate = cooperationStartDate;
        this.serviceCost = serviceCost;
        this.contactName = contactName;
        this.contactRole = contactRole;
        this.contactPhone = contactPhone;
        this.contactEmail = contactEmail;
        this.stage = stage;
    }

    public boolean isPkgSmm() {
        return pkgSmm;
    }

    public boolean isPkgShoot() {
        return pkgShoot;
    }

    public boolean isPkgTarget() {
        return pkgTarget;
    }

    public Integer getPostsPerMonth() {
        return postsPerMonth;
    }

    public Integer getStoriesPerMonth() {
        return storiesPerMonth;
    }

    public Integer getReelsPerMonth() {
        return reelsPerMonth;
    }

    public PaymentTerms getPaymentTerms() {
        return paymentTerms;
    }

    public int getCycleStartDay() {
        return cycleStartDay;
    }

    public void updatePackage(boolean smm, boolean shoot, boolean target, Integer posts, Integer stories,
                              Integer reels, PaymentTerms terms, int cycleStartDay, BigDecimal monthlyAmount) {
        this.pkgSmm = smm;
        this.pkgShoot = shoot;
        this.pkgTarget = target;
        this.postsPerMonth = posts;
        this.storiesPerMonth = stories;
        this.reelsPerMonth = reels;
        this.paymentTerms = terms;
        this.cycleStartDay = cycleStartDay;
        this.serviceCost = monthlyAmount;
    }

    public void updateStage(ClientStage stage) {
        this.stage = stage;
    }

    public void updateStatus(ClientStatus status) {
        changeStatus(status);
    }

    /** Going into the archive starts the 30 days; coming back out stops them. */
    private void changeStatus(ClientStatus next) {
        if (next == ClientStatus.ARCHIVED && this.status != ClientStatus.ARCHIVED) {
            this.archivedAt = Instant.now();
            this.archiveWarnedAt = null;
            this.archiveClearedAt = null;
        } else if (next != ClientStatus.ARCHIVED) {
            this.archivedAt = null;
            this.archiveWarnedAt = null;
        }
        this.status = next;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public Instant getArchiveWarnedAt() {
        return archiveWarnedAt;
    }

    public Instant getArchiveClearedAt() {
        return archiveClearedAt;
    }

    public void markArchiveWarned(Instant at) {
        this.archiveWarnedAt = at;
    }

    public void markArchiveCleared(Instant at) {
        this.archiveClearedAt = at;
    }

    /** Moves the client to the trash. It disappears from every read at once; nothing else is touched. */
    public void moveToTrash(Instant at, UUID byUserId, String byName) {
        this.deletedAt = at;
        this.deletedById = byUserId;
        this.deletedByName = byName;
    }
}
