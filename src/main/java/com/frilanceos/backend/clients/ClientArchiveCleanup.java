package com.frilanceos.backend.clients;

import com.frilanceos.backend.contentplan.PostMediaService;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.targets.TargetCreativeRepository;
import com.frilanceos.backend.targets.TargetCreativeService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Diana, Dec 27: keep everything while a client works with the agency; once it goes to «Архів»,
 * its posts, photos, videos and files are deleted 30 days later, with a warning 7 days before.
 * The client's card, notes and money records stay, so the archive and «Фінанси» keep their history.
 * Coming back out of the archive before the 30 days stops it (see {@link Client}).
 */
@Service
public class ClientArchiveCleanup {

    public static final int KEEP_DAYS = 30;
    public static final int WARN_DAYS_BEFORE = 7;
    private static final ZoneId KYIV = ZoneId.of("Europe/Kyiv");

    private final ClientRepository clientRepository;
    private final PostRepository postRepository;
    private final PostMediaService postMediaService;
    private final ClientAttachmentsService attachmentsService;
    private final ClientFileRepository fileRepository;
    private final ClientLinkRepository linkRepository;
    private final TargetCreativeService creativeService;
    private final TargetCreativeRepository creativeRepository;

    public ClientArchiveCleanup(ClientRepository clientRepository, PostRepository postRepository,
                                PostMediaService postMediaService, ClientAttachmentsService attachmentsService,
                                ClientFileRepository fileRepository, ClientLinkRepository linkRepository,
                                TargetCreativeService creativeService, TargetCreativeRepository creativeRepository) {
        this.clientRepository = clientRepository;
        this.postRepository = postRepository;
        this.postMediaService = postMediaService;
        this.attachmentsService = attachmentsService;
        this.fileRepository = fileRepository;
        this.linkRepository = linkRepository;
        this.creativeService = creativeService;
        this.creativeRepository = creativeRepository;
    }

    /** One archived client to warn about. */
    public record Due(UUID ownerId, UUID clientId, String clientName, LocalDate deletesOn) {
    }

    /** The day an archived client's data goes, or null when it isn't archived or is already cleared. */
    public static LocalDate deletesOn(Client client) {
        if (client.getStatus() != ClientStatus.ARCHIVED || client.getArchivedAt() == null
                || client.getArchiveClearedAt() != null) {
            return null;
        }
        return client.getArchivedAt().plus(Duration.ofDays(KEEP_DAYS)).atZone(KYIV).toLocalDate();
    }

    /** Archived clients whose data goes within {@link #WARN_DAYS_BEFORE} days and that weren't warned yet; marks them. */
    @Transactional
    public List<Due> takeDueForWarning(Instant now) {
        Instant cutoff = now.minus(Duration.ofDays(KEEP_DAYS - WARN_DAYS_BEFORE));
        return clientRepository.findByStatusAndArchivedAtBeforeAndArchiveClearedAtIsNull(ClientStatus.ARCHIVED, cutoff)
                .stream()
                .filter(client -> client.getArchiveWarnedAt() == null)
                .map(client -> {
                    client.markArchiveWarned(now);
                    return new Due(client.getOwnerId(), client.getId(), client.getName(), deletesOn(client));
                })
                .toList();
    }

    /** Deletes the posts and files of every client archived {@link #KEEP_DAYS} days ago. Returns how many. */
    @Transactional
    public int clearExpired(Instant now) {
        Instant cutoff = now.minus(Duration.ofDays(KEEP_DAYS));
        List<Client> expired = clientRepository.findByStatusAndArchivedAtBeforeAndArchiveClearedAtIsNull(
                ClientStatus.ARCHIVED, cutoff);
        for (Client client : expired) {
            UUID ownerId = client.getOwnerId();
            UUID clientId = client.getId();
            // The bytes go after the commit; the rows go now.
            postMediaService.deleteStoredFilesOf(ownerId, clientId);
            attachmentsService.deleteStoredFilesOf(ownerId, clientId);
            creativeService.deleteStoredFilesOf(ownerId, clientId);
            postRepository.deleteByOwnerIdAndClientId(ownerId, clientId);
            fileRepository.deleteByOwnerIdAndClientId(ownerId, clientId);
            linkRepository.deleteByOwnerIdAndClientId(ownerId, clientId);
            creativeRepository.deleteByOwnerIdAndClientId(ownerId, clientId);
            client.markArchiveCleared(now);
        }
        return expired.size();
    }
}
