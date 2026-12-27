package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.ContentPlanDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostDto;
import com.frilanceos.backend.contentplan.dto.CreatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRatingRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostStatusRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content-plan")
public class ContentPlanController {

    private final ContentPlanService contentPlanService;

    public ContentPlanController(ContentPlanService contentPlanService) {
        this.contentPlanService = contentPlanService;
    }

    /** {@code month} is {@code YYYY-MM}; omitted means the current month. */
    @GetMapping
    public ResponseEntity<ContentPlanDto> getPlan(@AuthenticationPrincipal SecurityUser currentUser,
                                                   @RequestParam(required = false) UUID clientId,
                                                   @RequestParam(required = false) String month) {
        return ResponseEntity.ok(contentPlanService.getPlan(currentUser, clientId, month));
    }

    @PostMapping("/posts")
    public ResponseEntity<PostDto> createPost(@AuthenticationPrincipal SecurityUser currentUser,
                                               @Valid @RequestBody CreatePostRequest request) {
        return ResponseEntity.ok(contentPlanService.createPost(currentUser, request));
    }

    @PutMapping("/posts/{id}")
    public ResponseEntity<PostDto> updatePost(@AuthenticationPrincipal SecurityUser currentUser,
                                               @PathVariable UUID id,
                                               @Valid @RequestBody UpdatePostRequest request) {
        return ResponseEntity.ok(contentPlanService.updatePost(currentUser, id, request));
    }

    @PatchMapping("/posts/{id}/status")
    public ResponseEntity<PostDto> updateStatus(@AuthenticationPrincipal SecurityUser currentUser,
                                                 @PathVariable UUID id,
                                                 @Valid @RequestBody UpdatePostStatusRequest request) {
        return ResponseEntity.ok(contentPlanService.updateStatus(currentUser, id, request));
    }

    @PatchMapping("/posts/{id}/date")
    public ResponseEntity<PostDto> movePost(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID id,
                                            @Valid @RequestBody com.frilanceos.backend.contentplan.dto.MovePostRequest request) {
        return ResponseEntity.ok(contentPlanService.movePost(currentUser, id, request));
    }

    @PatchMapping("/posts/{id}/rating")
    public ResponseEntity<PostDto> updateRating(@AuthenticationPrincipal SecurityUser currentUser,
                                                 @PathVariable UUID id,
                                                 @Valid @RequestBody UpdatePostRatingRequest request) {
        return ResponseEntity.ok(contentPlanService.updateRating(currentUser, id, request));
    }

    @DeleteMapping("/posts/{id}")
    public ResponseEntity<Void> deletePost(@AuthenticationPrincipal SecurityUser currentUser,
                                            @PathVariable UUID id) {
        contentPlanService.deletePost(currentUser, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/posts/{id}/check")
    public ResponseEntity<PostDto> check(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id,
                                         @RequestBody ContentPlanService.CheckRequest request) {
        return ResponseEntity.ok(contentPlanService.check(currentUser, id, request));
    }

    @GetMapping("/posts/{id}/checks")
    public ResponseEntity<java.util.List<ContentPlanService.CheckDto>> checks(
            @AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        return ResponseEntity.ok(contentPlanService.checks(currentUser, id));
    }
}
