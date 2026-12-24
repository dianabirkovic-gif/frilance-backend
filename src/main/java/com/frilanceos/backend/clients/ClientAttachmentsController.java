package com.frilanceos.backend.clients;

import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientFileDto;
import com.frilanceos.backend.clients.dto.ClientAttachmentsResponse.ClientNoteDto;
import com.frilanceos.backend.clients.dto.ClientNoteRequest;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/clients/{clientId}")
public class ClientAttachmentsController {

    private final ClientAttachmentsService service;

    public ClientAttachmentsController(ClientAttachmentsService service) {
        this.service = service;
    }

    @GetMapping("/notes")
    public List<ClientNoteDto> listNotes(@AuthenticationPrincipal SecurityUser currentUser,
                                          @PathVariable UUID clientId) {
        return service.listNotes(currentUser, clientId);
    }

    @PostMapping("/notes")
    public ClientNoteDto addNote(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                  @Valid @RequestBody ClientNoteRequest request) {
        return service.addNote(currentUser, clientId, request.body());
    }

    @PutMapping("/notes/{noteId}")
    public ClientNoteDto editNote(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                   @PathVariable UUID noteId, @Valid @RequestBody ClientNoteRequest request) {
        return service.editNote(currentUser, clientId, noteId, request.body());
    }

    @DeleteMapping("/notes/{noteId}")
    public ResponseEntity<Void> deleteNote(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID clientId, @PathVariable UUID noteId) {
        service.deleteNote(currentUser, clientId, noteId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/links")
    public List<ClientAttachmentsResponse.ClientLinkDto> listLinks(@AuthenticationPrincipal SecurityUser currentUser,
                                                                    @PathVariable UUID clientId) {
        return service.listLinks(currentUser, clientId);
    }

    @PostMapping("/links")
    public ClientAttachmentsResponse.ClientLinkDto addLink(@AuthenticationPrincipal SecurityUser currentUser,
                                                           @PathVariable UUID clientId,
                                                           @Valid @RequestBody com.frilanceos.backend.clients.dto.ClientLinkRequest request) {
        return service.addLink(currentUser, clientId, request.title(), request.url());
    }

    @DeleteMapping("/links/{linkId}")
    public ResponseEntity<Void> deleteLink(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID clientId, @PathVariable UUID linkId) {
        service.deleteLink(currentUser, clientId, linkId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/files")
    public List<ClientFileDto> listFiles(@AuthenticationPrincipal SecurityUser currentUser,
                                          @PathVariable UUID clientId) {
        return service.listFiles(currentUser, clientId);
    }

    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ClientFileDto upload(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                 @RequestParam("file") MultipartFile file) {
        return service.upload(currentUser, clientId, file);
    }

    /**
     * Always an attachment, never inline, and {@code nosniff}: whatever is in the
     * file, the browser saves it rather than rendering it in this origin.
     */
    @GetMapping("/files/{fileId}/download")
    public ResponseEntity<org.springframework.core.io.Resource> download(
            @AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
            @PathVariable UUID fileId) {
        ClientAttachmentsService.Download download = service.download(currentUser, clientId, fileId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                .contentLength(download.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(download.name(), StandardCharsets.UTF_8).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(download.content());
    }

    @DeleteMapping("/files/{fileId}")
    public ResponseEntity<Void> deleteFile(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID clientId, @PathVariable UUID fileId) {
        service.deleteFile(currentUser, clientId, fileId);
        return ResponseEntity.noContent().build();
    }
}
