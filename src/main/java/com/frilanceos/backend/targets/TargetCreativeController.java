package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.targets.dto.CreativeRequests.UpdateCreativeRequest;
import com.frilanceos.backend.targets.dto.CreativeResponse.CreativeDto;
import com.frilanceos.backend.targets.dto.CreativeResponse.CreativeListDto;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.core.io.Resource;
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
@RequestMapping("/api/v1/target/creatives")
public class TargetCreativeController {

    private final TargetCreativeService service;

    public TargetCreativeController(TargetCreativeService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<CreativeListDto> list(@AuthenticationPrincipal SecurityUser currentUser,
                                                @RequestParam(required = false) UUID clientId) {
        return ResponseEntity.ok(service.list(currentUser, clientId));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CreativeDto> upload(@AuthenticationPrincipal SecurityUser currentUser,
                                              @RequestParam UUID clientId,
                                              @RequestParam(required = false) UUID campaignId,
                                              @RequestParam(required = false) String name,
                                              @RequestParam("file") MultipartFile file) {
        return ResponseEntity.ok(service.upload(currentUser, clientId, campaignId, name, file));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CreativeDto> update(@AuthenticationPrincipal SecurityUser currentUser,
                                              @PathVariable UUID id,
                                              @Valid @RequestBody UpdateCreativeRequest request) {
        return ResponseEntity.ok(service.update(currentUser, id, request.name(), request.campaignId()));
    }

    /**
     * The bytes, served as the verified type with {@code nosniff} and a sandboxing
     * CSP: whatever is in the file, the browser never renders it as a page in this
     * origin. The app fetches it with the bearer token and shows it from a blob URL;
     * Range requests work, so a video can seek.
     */
    @GetMapping("/{id}/content")
    public ResponseEntity<Resource> content(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID id) {
        TargetCreativeService.Content content = service.content(currentUser, id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(content.name(), StandardCharsets.UTF_8).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(content.content());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        service.delete(currentUser, id);
        return ResponseEntity.noContent().build();
    }
}
