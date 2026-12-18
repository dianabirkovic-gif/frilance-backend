package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostMediaDto;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/content-plan/posts/{postId}/media")
public class PostMediaController {

    private final PostMediaService mediaService;

    public PostMediaController(PostMediaService mediaService) {
        this.mediaService = mediaService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PostMediaDto> upload(@AuthenticationPrincipal SecurityUser currentUser,
                                               @PathVariable UUID postId,
                                               @RequestParam("file") MultipartFile file) {
        return ResponseEntity.ok(mediaService.upload(currentUser, postId, file));
    }

    /** Served like an ad creative: the verified type, nosniff and a sandboxing CSP. */
    @GetMapping("/{mediaId}/content")
    public ResponseEntity<Resource> content(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID postId, @PathVariable UUID mediaId) {
        return serve(mediaService.content(currentUser, postId, mediaId), "private, no-store");
    }

    @DeleteMapping("/{mediaId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SecurityUser currentUser,
                                       @PathVariable UUID postId, @PathVariable UUID mediaId) {
        mediaService.delete(currentUser, postId, mediaId);
        return ResponseEntity.noContent().build();
    }

    /**
     * The bytes as the verified type. Whatever is in the file, the browser never
     * runs it as a page on this site; Range requests work, so a video can seek.
     */
    public static ResponseEntity<Resource> serve(PostMediaService.Content content, String cacheControl) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(content.name(), StandardCharsets.UTF_8).build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .header(HttpHeaders.CACHE_CONTROL, cacheControl)
                .body(content.content());
    }
}
