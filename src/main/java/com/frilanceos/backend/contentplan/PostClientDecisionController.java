package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.portal.ClientPortalService;
import com.frilanceos.backend.portal.PortalDtos.PortalDecisionDto;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The team's view of a post's answers from the client's cabinet: who approved, who asked for what. */
@RestController
public class PostClientDecisionController {

    private final PostRepository postRepository;
    private final PostClientDecisionRepository decisionRepository;
    private final AccessService accessService;
    private final ClientVisibility clientVisibility;

    public PostClientDecisionController(PostRepository postRepository, PostClientDecisionRepository decisionRepository,
                                        AccessService accessService, ClientVisibility clientVisibility) {
        this.postRepository = postRepository;
        this.decisionRepository = decisionRepository;
        this.accessService = accessService;
        this.clientVisibility = clientVisibility;
    }

    @GetMapping("/api/v1/content-plan/posts/{postId}/client-decisions")
    @Transactional(readOnly = true)
    public List<PortalDecisionDto> list(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID postId) {
        accessService.requireView(currentUser, AppSection.CONTENT);
        UUID tenantId = TenantContext.currentTenantId();
        Post post = postRepository.findById(postId)
                .filter(candidate -> candidate.getOwnerId().equals(tenantId))
                .orElseThrow(() -> ApiException.notFound("Post not found"));
        try {
            clientVisibility.findVisibleOrThrow(currentUser, post.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Post not found");
        }
        return decisionRepository.findByOwnerIdAndPostIdOrderByDecidedAtAsc(tenantId, post.getId()).stream()
                .map(ClientPortalService::toDecisionDto)
                .toList();
    }
}
