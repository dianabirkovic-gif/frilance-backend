package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.EmptyTrashResultDto;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.TrashDto;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.TrashedClientDto;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.targets.TargetCreativeService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The clients' trash: moving a client out of sight, bringing it back, and deleting it for good.
 *
 * <p>Moving to the trash changes one column and nothing else, so a restore returns the client
 * with all its posts, campaigns, statistics, creatives, files and notes exactly as they were. The
 * client is hidden from every read by {@link Client}'s own filter; the trash reads the same rows
 * through {@link TrashedClient}.
 *
 * <p>Everything here is the agency owner's — the same bar as editing a card, because deleting a
 * client is the most destructive thing the section does. A client leaves the trash for good in
 * three ways: «видалити назавжди», emptying the trash, or the daily purge once it has been here
 * longer than {@code app.trash.retention-days}.
 *
 * <p>Purging is what does the work the database cannot: the notes, files, campaigns, statistics,
 * creatives, tasks and staffing cascade from the {@code client} row, but the stored bytes of files
 * and creatives live outside the database and the content plan's posts have no foreign key, so
 * both are removed here. Finance entries are never touched — money that moved is a record of the
 * agency, not the client's data — and lose only their link to the client.
 */
@Service
public class ClientTrashService {

    private static final Logger log = LoggerFactory.getLogger(ClientTrashService.class);

    private final ClientVisibility clientVisibility;
    private final TrashedClientRepository trashedClientRepository;
    private final ClientAttachmentsService clientAttachmentsService;
    private final TargetCreativeService targetCreativeService;
    private final PostRepository postRepository;
    private final com.frilanceos.backend.contentplan.PostMediaService postMediaService;
    private final UserAccountRepository userAccountRepository;
    private final AccessService accessService;
    private final TransactionTemplate transactionTemplate;
    private final int retentionDays;

    public ClientTrashService(ClientVisibility clientVisibility, TrashedClientRepository trashedClientRepository,
                              ClientAttachmentsService clientAttachmentsService,
                              TargetCreativeService targetCreativeService, PostRepository postRepository,
                              com.frilanceos.backend.contentplan.PostMediaService postMediaService,
                              UserAccountRepository userAccountRepository, AccessService accessService,
                              PlatformTransactionManager transactionManager,
                              @Value("${app.trash.retention-days:30}") int retentionDays) {
        this.clientVisibility = clientVisibility;
        this.trashedClientRepository = trashedClientRepository;
        this.clientAttachmentsService = clientAttachmentsService;
        this.targetCreativeService = targetCreativeService;
        this.postRepository = postRepository;
        this.postMediaService = postMediaService;
        this.userAccountRepository = userAccountRepository;
        this.accessService = accessService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.retentionDays = retentionDays;
    }

    /** «Видалити»: the client disappears from the app, recoverable until it is purged. */
    @Transactional
    public void moveToTrash(SecurityUser currentUser, UUID clientId) {
        requireOwnsTenant(currentUser);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, clientId);
        client.moveToTrash(Instant.now(), currentUser.getUserId(), nameOf(currentUser));
    }

    @Transactional(readOnly = true)
    public TrashDto list(SecurityUser currentUser) {
        requireOwnsTenant(currentUser);
        List<TrashedClientDto> clients = trashedClientRepository
                .findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(TenantContext.currentTenantId())
                .stream()
                .map(this::toDto)
                .toList();
        return new TrashDto(clients, retentionDays);
    }

    /** Back among the living, with everything it had. */
    @Transactional
    public void restore(SecurityUser currentUser, UUID clientId) {
        requireOwnsTenant(currentUser);
        findTrashedOrThrow(clientId).restore();
    }

    /** «Видалити назавжди»: only a client already in the trash — an active one must go through it first. */
    @Transactional
    public void purge(SecurityUser currentUser, UUID clientId) {
        requireOwnsTenant(currentUser);
        purgeOne(findTrashedOrThrow(clientId));
    }

    @Transactional
    public EmptyTrashResultDto emptyTrash(SecurityUser currentUser) {
        requireOwnsTenant(currentUser);
        List<TrashedClient> all = trashedClientRepository
                .findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(TenantContext.currentTenantId());
        all.forEach(this::purgeOne);
        return new EmptyTrashResultDto(all.size());
    }

    /**
     * The daily housekeeping: deletes every client that has been in the trash longer than the
     * retention period, in any tenant. One transaction per client, so a failure on one (a file
     * that will not delete) is logged and does not stop the rest; it is retried the next day.
     *
     * @return how many clients were deleted
     */
    public int purgeExpired() {
        return purgeOlderThan(Instant.now().minus(Duration.ofDays(retentionDays)));
    }

    int purgeOlderThan(Instant cutoff) {
        int purged = 0;
        for (TrashedClient expired : trashedClientRepository.findByDeletedAtBefore(cutoff)) {
            UUID id = expired.getId();
            try {
                transactionTemplate.executeWithoutResult(status ->
                        trashedClientRepository.findById(id)
                                .filter(candidate -> candidate.getDeletedAt() != null)
                                .ifPresent(this::purgeOne));
                purged++;
            } catch (RuntimeException e) {
                log.error("Could not purge client {} from the trash; will retry", id, e);
            }
        }
        return purged;
    }

    /** Must run inside a transaction: the file deletions are registered to run after it commits. */
    private void purgeOne(TrashedClient trashed) {
        clientAttachmentsService.deleteStoredFilesOf(trashed.getOwnerId(), trashed.getId());
        targetCreativeService.deleteStoredFilesOf(trashed.getOwnerId(), trashed.getId());
        postMediaService.deleteStoredFilesOf(trashed.getOwnerId(), trashed.getId());
        postRepository.deleteByOwnerIdAndClientId(trashed.getOwnerId(), trashed.getId());
        trashedClientRepository.delete(trashed);
    }

    /** 404 for a client that is not in this tenant's trash — including one that is not deleted at all. */
    private TrashedClient findTrashedOrThrow(UUID clientId) {
        return trashedClientRepository
                .findByOwnerIdAndIdAndDeletedAtIsNotNull(TenantContext.currentTenantId(), clientId)
                .orElseThrow(() -> ApiException.notFound("Client not found in the trash"));
    }

    private TrashedClientDto toDto(TrashedClient client) {
        return new TrashedClientDto(client.getId().toString(), client.getName(), client.getNiche(),
                client.getDeletedAt(), client.getDeletedByName(),
                client.getDeletedAt().plus(Duration.ofDays(retentionDays)));
    }

    private void requireOwnsTenant(SecurityUser currentUser) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the agency owner can delete or restore a client");
        }
    }

    private String nameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId()).map(UserAccount::getFullName).orElse(null);
    }
}
