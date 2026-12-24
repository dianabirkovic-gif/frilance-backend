package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientFileDto;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientLinkDto;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientNoteDto;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.storage.FileStorage;
import com.frilanceos.backend.common.tenant.TenantContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/**
 * Notes and files on a client card (see {@code new-requirements.md} #30).
 *
 * <p>Both are <em>shared</em>: whoever can see the client sees them, which is
 * the same row-scoping every other client-bound screen uses — every method goes
 * through {@link ClientVisibility}, so a client the member may not see is a 404
 * here too, not a list that happens to be empty.
 *
 * <p>Reading needs the Clients grant; adding needs its edit level. Changing or
 * removing something is for whoever put it there, and for the agency owner, who
 * may clear anything off their own clients.
 */
@Service
public class ClientAttachmentsService {

    /** Mirrors {@code spring.servlet.multipart.max-file-size}; checked again here so the rule is in code, not only config. */
    static final long MAX_FILE_BYTES = 10L * 1024 * 1024;

    /**
     * What may be uploaded, by extension — and the content type the download is
     * served as. The browser's own claim about the type is never trusted or
     * echoed: a file renamed to look harmless would otherwise be served as
     * whatever its uploader said it was. Nothing executable or scriptable
     * (html, svg, js, exe, …) is on the list.
     */
    private static final Map<String, String> ALLOWED_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("zip", "application/zip"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("mov", "video/quicktime"));

    static final String UNSUPPORTED_TYPE_CODE = "UNSUPPORTED_FILE_TYPE";
    static final String FILE_TOO_LARGE_CODE = "FILE_TOO_LARGE";

    private final ClientNoteRepository noteRepository;
    private final ClientLinkRepository linkRepository;
    private final ClientFileRepository fileRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;
    private final FileStorage fileStorage;

    public ClientAttachmentsService(ClientNoteRepository noteRepository, ClientFileRepository fileRepository,
                                     ClientLinkRepository linkRepository,
                                     ClientVisibility clientVisibility, AccessService accessService,
                                     UserAccountRepository userAccountRepository, FileStorage fileStorage) {
        this.linkRepository = linkRepository;
        this.noteRepository = noteRepository;
        this.fileRepository = fileRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.userAccountRepository = userAccountRepository;
        this.fileStorage = fileStorage;
    }

    // ---- Notes -------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ClientNoteDto> listNotes(SecurityUser currentUser, UUID clientId) {
        Client client = visibleClientForReading(currentUser, clientId);
        return noteRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(client.getOwnerId(), client.getId())
                .stream().map(note -> toDto(note, currentUser)).toList();
    }

    @Transactional
    public ClientNoteDto addNote(SecurityUser currentUser, UUID clientId, String body) {
        Client client = visibleClientForWriting(currentUser, clientId);
        ClientNote note = noteRepository.save(new ClientNote(client.getOwnerId(), client.getId(),
                currentUser.getUserId(), nameOf(currentUser), body.trim()));
        return toDto(note, currentUser);
    }

    @Transactional
    public ClientNoteDto editNote(SecurityUser currentUser, UUID clientId, UUID noteId, String body) {
        ClientNote note = modifiableNote(currentUser, clientId, noteId);
        note.edit(body.trim());
        return toDto(note, currentUser);
    }

    @Transactional
    public void deleteNote(SecurityUser currentUser, UUID clientId, UUID noteId) {
        noteRepository.delete(modifiableNote(currentUser, clientId, noteId));
    }

    private ClientNote modifiableNote(SecurityUser currentUser, UUID clientId, UUID noteId) {
        Client client = visibleClientForWriting(currentUser, clientId);
        ClientNote note = noteRepository.findByOwnerIdAndClientIdAndId(client.getOwnerId(), client.getId(), noteId)
                .orElseThrow(() -> ApiException.notFound("Note not found"));
        if (!canModify(currentUser, note.getAuthorId())) {
            throw ApiException.forbidden("Only the author or the agency owner can change this note");
        }
        return note;
    }

    // ---- Links -------------------------------------------------------------

    static final int MAX_LINKS = 200;

    @Transactional(readOnly = true)
    public List<ClientLinkDto> listLinks(SecurityUser currentUser, UUID clientId) {
        Client client = visibleClientForReading(currentUser, clientId);
        return linkRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(client.getOwnerId(), client.getId())
                .stream().map(link -> toDto(link, currentUser)).toList();
    }

    @Transactional
    public ClientLinkDto addLink(SecurityUser currentUser, UUID clientId, String title, String url) {
        Client client = visibleClientForWriting(currentUser, clientId);
        java.net.URI uri = parseLink(url);
        if (linkRepository.countByOwnerIdAndClientId(client.getOwnerId(), client.getId()) >= MAX_LINKS) {
            throw ApiException.badRequest("Too many links").withCode("TOO_MANY_LINKS");
        }
        String name = title == null || title.isBlank() ? uri.getHost().replaceFirst("^www\\.", "") : title.strip();
        ClientLink link = linkRepository.save(new ClientLink(client.getOwnerId(), client.getId(), name,
                uri.toString(), currentUser.getUserId(), nameOf(currentUser)));
        return toDto(link, currentUser);
    }

    @Transactional
    public void deleteLink(SecurityUser currentUser, UUID clientId, UUID linkId) {
        Client client = visibleClientForWriting(currentUser, clientId);
        ClientLink link = linkRepository.findByOwnerIdAndClientIdAndId(client.getOwnerId(), client.getId(), linkId)
                .orElseThrow(() -> ApiException.notFound("Link not found"));
        if (!canModify(currentUser, link.getAddedById())) {
            throw ApiException.forbidden("Only whoever added it or the agency owner can delete this link");
        }
        linkRepository.delete(link);
    }

    /** Only a web address: http or https with a host, nothing a browser would run or open locally. */
    static java.net.URI parseLink(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (!value.matches("(?i)^https?://.*")) {
            value = "https://" + value;
        }
        try {
            java.net.URI uri = new java.net.URI(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null
                    || !uri.getHost().contains(".") || uri.getUserInfo() != null) {
                throw ApiException.badRequest("Not a web address").withCode("INVALID_LINK");
            }
            return uri;
        } catch (java.net.URISyntaxException e) {
            throw ApiException.badRequest("Not a web address").withCode("INVALID_LINK");
        }
    }

    // ---- Files -------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ClientFileDto> listFiles(SecurityUser currentUser, UUID clientId) {
        Client client = visibleClientForReading(currentUser, clientId);
        return fileRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(client.getOwnerId(), client.getId())
                .stream().map(file -> toDto(file, currentUser)).toList();
    }

    @Transactional
    public ClientFileDto upload(SecurityUser currentUser, UUID clientId, MultipartFile upload) {
        Client client = visibleClientForWriting(currentUser, clientId);

        if (upload == null || upload.isEmpty()) {
            throw ApiException.badRequest("File is empty");
        }
        if (upload.getSize() > MAX_FILE_BYTES) {
            throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "File is too large",
                    FILE_TOO_LARGE_CODE);
        }
        String name = displayName(upload.getOriginalFilename());
        String contentType = ALLOWED_TYPES.get(extensionOf(name));
        if (contentType == null) {
            throw ApiException.badRequest("This file type is not allowed").withCode(UNSUPPORTED_TYPE_CODE);
        }

        try (InputStream head = upload.getInputStream()) {
            if (!matchesSignature(extensionOf(name), head.readNBytes(16))) {
                throw ApiException.badRequest("File content does not match its type").withCode(UNSUPPORTED_TYPE_CODE);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        String key;
        try (InputStream content = upload.getInputStream()) {
            key = fileStorage.store(content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // If the row never commits, the bytes must not outlive it.
        removeStoredFileUnlessCommitted(key);

        ClientFile file = fileRepository.save(new ClientFile(client.getOwnerId(), client.getId(),
                currentUser.getUserId(), nameOf(currentUser), name, contentType, upload.getSize(), key));
        return toDto(file, currentUser);
    }

    /** What a download needs: the bytes and how to present them. */
    public record Download(Resource content, String name, String contentType, long sizeBytes) {
    }

    @Transactional(readOnly = true)
    public Download download(SecurityUser currentUser, UUID clientId, UUID fileId) {
        Client client = visibleClientForReading(currentUser, clientId);
        ClientFile file = fileRepository.findByOwnerIdAndClientIdAndId(client.getOwnerId(), client.getId(), fileId)
                .orElseThrow(() -> ApiException.notFound("File not found"));
        return new Download(fileStorage.load(file.getStorageKey()), file.getOriginalName(), file.getContentType(),
                file.getSizeBytes());
    }

    @Transactional
    public void deleteFile(SecurityUser currentUser, UUID clientId, UUID fileId) {
        Client client = visibleClientForWriting(currentUser, clientId);
        ClientFile file = fileRepository.findByOwnerIdAndClientIdAndId(client.getOwnerId(), client.getId(), fileId)
                .orElseThrow(() -> ApiException.notFound("File not found"));
        if (!canModify(currentUser, file.getUploadedById())) {
            throw ApiException.forbidden("Only the uploader or the agency owner can delete this file");
        }
        fileRepository.delete(file);
        deleteStoredFileAfterCommit(file.getStorageKey());
    }

    /**
     * Called by {@code ClientTrashService} when a client is deleted for good: the rows go
     * with the client (ON DELETE CASCADE), the bytes would not. Takes ids, not a {@code Client}: by
     * then the client is in the trash and the entity filters it out.
     */
    @Transactional(readOnly = true)
    public void deleteStoredFilesOf(UUID ownerId, UUID clientId) {
        fileRepository.findByOwnerIdAndClientIdOrderByCreatedAtDesc(ownerId, clientId)
                .forEach(file -> deleteStoredFileAfterCommit(file.getStorageKey()));
    }

    // ---- Shared ------------------------------------------------------------

    private Client visibleClientForReading(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.CLIENTS);
        return clientVisibility.findVisibleOrThrow(currentUser, clientId);
    }

    private Client visibleClientForWriting(SecurityUser currentUser, UUID clientId) {
        accessService.requireEdit(currentUser, AppSection.CLIENTS);
        return clientVisibility.findVisibleOrThrow(currentUser, clientId);
    }

    private static boolean canModify(SecurityUser currentUser, UUID authorId) {
        return authorId.equals(currentUser.getUserId())
                || RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant();
    }

    private ClientNoteDto toDto(ClientNote note, SecurityUser currentUser) {
        return new ClientNoteDto(note.getId().toString(), note.getBody(), note.getAuthorName(),
                note.getCreatedAt(), note.getUpdatedAt(), canModify(currentUser, note.getAuthorId()));
    }

    private ClientLinkDto toDto(ClientLink link, SecurityUser currentUser) {
        return new ClientLinkDto(link.getId().toString(), link.getTitle(), link.getUrl(), link.getAddedByName(),
                link.getCreatedAt(), canModify(currentUser, link.getAddedById()));
    }

    private ClientFileDto toDto(ClientFile file, SecurityUser currentUser) {
        return new ClientFileDto(file.getId().toString(), file.getOriginalName(), file.getContentType(),
                file.getSizeBytes(), file.getUploadedByName(), file.getCreatedAt(),
                canModify(currentUser, file.getUploadedById()));
    }

    private String nameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .map(account -> account.getFullName())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
    }

    /** Only the last path segment, whatever separator the client's OS used, trimmed to the column. */
    static String displayName(String original) {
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

    /**
     * Magic-byte check for the types that have one. Extensions with no reliable
     * signature (legacy Office, txt, csv, mp4/mov) pass on extension alone.
     */
    static boolean matchesSignature(String ext, byte[] h) {
        return switch (ext) {
            case "pdf" -> startsWith(h, 0, '%', 'P', 'D', 'F', '-');
            case "png" -> startsWith(h, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
            case "jpg", "jpeg" -> startsWith(h, 0, 0xFF, 0xD8, 0xFF);
            case "gif" -> startsWith(h, 0, 'G', 'I', 'F', '8') && h.length > 4 && (h[4] == '7' || h[4] == '9')
                    && h.length > 5 && h[5] == 'a';
            case "webp" -> startsWith(h, 0, 'R', 'I', 'F', 'F') && startsWith(h, 8, 'W', 'E', 'B', 'P');
            case "docx", "xlsx", "pptx", "zip" -> startsWith(h, 0, 'P', 'K', 0x03, 0x04)
                    || startsWith(h, 0, 'P', 'K', 0x05, 0x06);
            default -> true;
        };
    }

    private static boolean startsWith(byte[] h, int offset, int... expected) {
        if (h.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((h[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }

    static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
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
