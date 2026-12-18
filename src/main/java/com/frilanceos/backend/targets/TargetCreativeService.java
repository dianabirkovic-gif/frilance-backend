package com.frilanceos.backend.targets;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.storage.FileStorage;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CreativeResponse.CampaignOptionDto;
import com.frilanceos.backend.targets.dto.CreativeResponse.CreativeDto;
import com.frilanceos.backend.targets.dto.CreativeResponse.CreativeListDto;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/**
 * Ad creatives — static images and videos — kept per client and optionally tied
 * to one of its campaigns.
 *
 * <p>Every file passes {@link CreativeFiles}: the extension picks the type, the
 * leading bytes must prove it, and the type it is served as comes from that
 * allow-list — never from the browser's claim. Visibility is the section's
 * ({@link TargetScope}); a creative of a client the member cannot see is a 404.
 * Changing or removing one is for whoever uploaded it and for the agency owner.
 */
@Service
public class TargetCreativeService {

    static final String UNSUPPORTED_TYPE_CODE = "UNSUPPORTED_FILE_TYPE";
    static final String FILE_TOO_LARGE_CODE = "FILE_TOO_LARGE";

    private final TargetCreativeRepository creativeRepository;
    private final TargetCampaignRepository campaignRepository;
    private final TargetScope scope;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;
    private final FileStorage fileStorage;

    public TargetCreativeService(TargetCreativeRepository creativeRepository,
                                 TargetCampaignRepository campaignRepository, TargetScope scope,
                                 AccessService accessService, UserAccountRepository userAccountRepository,
                                 FileStorage fileStorage) {
        this.creativeRepository = creativeRepository;
        this.campaignRepository = campaignRepository;
        this.scope = scope;
        this.accessService = accessService;
        this.userAccountRepository = userAccountRepository;
        this.fileStorage = fileStorage;
    }

    @Transactional(readOnly = true)
    public CreativeListDto list(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.TARGET);
        List<Client> clients = scope.visibleClients(currentUser);
        Set<UUID> clientIds = scope.queriedClientIds(currentUser, clientId, clients);
        UUID tenantId = TenantContext.currentTenantId();

        List<TargetCreative> creatives = clientIds.isEmpty()
                ? List.of()
                : creativeRepository.findByOwnerIdAndClientIdInOrderByCreatedAtDesc(tenantId, clientIds);
        List<TargetCampaign> campaigns = clientIds.isEmpty()
                ? List.of()
                : campaignRepository.findByOwnerIdAndClientIdIn(tenantId, clientIds);

        return new CreativeListDto(
                clientId != null ? clientId.toString() : null,
                scope.picker(clients),
                campaigns.stream()
                        .map(campaign -> new CampaignOptionDto(campaign.getId().toString(),
                                campaign.getClientId().toString(), campaign.getName()))
                        .toList(),
                creatives.stream().map(creative -> toDto(creative, currentUser)).toList());
    }

    @Transactional
    public CreativeDto upload(SecurityUser currentUser, UUID clientId, UUID campaignId, String name,
                              MultipartFile upload) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        Client client = scope.visibleClient(currentUser, clientId);
        if (TargetScope.isCompleted(client)) {
            throw ApiException.badRequest("Cannot add a creative for a completed client")
                    .withCode(TargetService.COMPLETED_CLIENT_CODE);
        }
        if (upload == null || upload.isEmpty()) {
            throw ApiException.badRequest("File is empty");
        }
        requireCampaignOfClient(campaignId, client);

        String originalName = displayName(upload.getOriginalFilename());
        byte[] header;
        try (InputStream in = upload.getInputStream()) {
            header = in.readNBytes(CreativeFiles.HEADER_BYTES);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        CreativeFiles.Type type = CreativeFiles.verified(originalName, header)
                .orElseThrow(() -> ApiException.badRequest("This file type is not allowed")
                        .withCode(UNSUPPORTED_TYPE_CODE));
        if (upload.getSize() > CreativeFiles.maxBytes(type.kind())) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "File is too large", FILE_TOO_LARGE_CODE);
        }

        String key;
        try (InputStream content = upload.getInputStream()) {
            key = fileStorage.store(content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // If the row never commits, the bytes must not outlive it.
        removeStoredFileUnlessCommitted(key);

        String title = name == null || name.isBlank() ? originalName : name.strip();
        TargetCreative creative = creativeRepository.save(new TargetCreative(client.getOwnerId(), client.getId(),
                campaignId, title.length() > 255 ? title.substring(0, 255) : title, type.kind(), originalName,
                type.contentType(), upload.getSize(), key, currentUser.getUserId(), nameOf(currentUser)));
        return toDto(creative, currentUser);
    }

    @Transactional
    public CreativeDto update(SecurityUser currentUser, UUID creativeId, String name, UUID campaignId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCreative creative = modifiable(currentUser, creativeId);
        Client client = scope.visibleClient(currentUser, creative.getClientId());
        requireCampaignOfClient(campaignId, client);
        creative.rename(name.strip(), campaignId);
        return toDto(creative, currentUser);
    }

    /** What serving a creative needs: the bytes and how to present them. */
    public record Content(Resource content, String name, String contentType, long sizeBytes) {
    }

    @Transactional(readOnly = true)
    public Content content(SecurityUser currentUser, UUID creativeId) {
        accessService.requireView(currentUser, AppSection.TARGET);
        TargetCreative creative = visibleOrThrow(currentUser, creativeId);
        return new Content(fileStorage.load(creative.getStorageKey()), creative.getOriginalName(),
                creative.getContentType(), creative.getSizeBytes());
    }

    @Transactional
    public void delete(SecurityUser currentUser, UUID creativeId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetCreative creative = modifiable(currentUser, creativeId);
        creativeRepository.delete(creative);
        deleteStoredFileAfterCommit(creative.getStorageKey());
    }

    /**
     * Called by {@code ClientTrashService} when a client is deleted for good: the rows go
     * with the client (ON DELETE CASCADE), the bytes would not. Takes ids, not a {@code Client}: by
     * then the client is in the trash and the entity filters it out.
     */
    @Transactional(readOnly = true)
    public void deleteStoredFilesOf(UUID ownerId, UUID clientId) {
        creativeRepository.findByOwnerIdAndClientId(ownerId, clientId)
                .forEach(creative -> deleteStoredFileAfterCommit(creative.getStorageKey()));
    }

    // ---- Shared ------------------------------------------------------------

    private TargetCreative visibleOrThrow(SecurityUser currentUser, UUID creativeId) {
        TargetCreative creative = creativeRepository.findById(creativeId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Creative not found"));
        try {
            scope.visibleClient(currentUser, creative.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Creative not found");
        }
        return creative;
    }

    private TargetCreative modifiable(SecurityUser currentUser, UUID creativeId) {
        TargetCreative creative = visibleOrThrow(currentUser, creativeId);
        if (!canModify(currentUser, creative)) {
            throw ApiException.forbidden("Only the uploader or the agency owner can change this creative");
        }
        return creative;
    }

    /** A creative may only be tied to a campaign of its own client (and tenant). */
    private void requireCampaignOfClient(UUID campaignId, Client client) {
        if (campaignId == null) {
            return;
        }
        TargetCampaign campaign = campaignRepository.findById(campaignId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Campaign not found"));
        if (!campaign.getClientId().equals(client.getId())) {
            throw ApiException.badRequest("The campaign belongs to another client");
        }
    }

    private static boolean canModify(SecurityUser currentUser, TargetCreative creative) {
        return currentUser.getUserId().equals(creative.getUploadedById())
                || RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant();
    }

    private CreativeDto toDto(TargetCreative creative, SecurityUser currentUser) {
        return new CreativeDto(creative.getId().toString(), creative.getClientId().toString(),
                creative.getCampaignId() != null ? creative.getCampaignId().toString() : null,
                creative.getName(), creative.getKind().name(), creative.getOriginalName(),
                creative.getContentType(), creative.getSizeBytes(), creative.getUploadedByName(),
                creative.getCreatedAt(), canModify(currentUser, creative));
    }

    private String nameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .map(UserAccount::getFullName)
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    /** Only the last path segment, whatever separator the client's OS used; no control characters. */
    public static String displayName(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).strip();
        if (name.isEmpty()) {
            throw ApiException.badRequest("File name is missing");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("File name contains invalid characters");
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private void removeStoredFileUnlessCommitted(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    fileStorage.delete(key);
                }
            }
        });
    }

    private void deleteStoredFileAfterCommit(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            fileStorage.delete(key);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                fileStorage.delete(key);
            }
        });
    }
}
