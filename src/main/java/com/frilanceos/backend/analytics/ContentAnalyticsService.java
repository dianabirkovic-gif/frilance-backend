package com.frilanceos.backend.analytics;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.ClientDecision;
import com.frilanceos.backend.contentplan.Post;
import com.frilanceos.backend.contentplan.PostClientDecision;
import com.frilanceos.backend.contentplan.PostClientDecisionRepository;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.contentplan.PostStatus;
import com.frilanceos.backend.contentplan.PostType;
import com.frilanceos.backend.contentplan.SocialPlatform;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Аналітика» → content (Diana, Dec 29): one month of a client's (or every visible client's)
 * content plan in numbers — what was planned and published, how it was rated, and how the client
 * answered posts sent for approval. Read straight from the posts and the client's decisions; the
 * month is the posts' scheduled date.
 */
@Service
public class ContentAnalyticsService {

    public record Counts(int planned, int published, int inWork, int rated, BigDecimal averageRating,
                         int sentToClient, int approvedFirstTime, int withChanges) {
    }

    public record ClientRow(String clientId, String clientName, Counts counts) {
    }

    public record PublishedPost(LocalDate date, String title, String type, List<String> platforms,
                                String clientName, Integer rating) {
    }

    public record ContentAnalytics(String month, String selectedClientId, Counts totals,
                                   Map<String, Integer> byType, List<ClientRow> byClient,
                                   List<PublishedPost> published) {
    }

    private final AccessService accessService;
    private final ClientVisibility clientVisibility;
    private final PostRepository postRepository;
    private final PostClientDecisionRepository decisionRepository;

    public ContentAnalyticsService(AccessService accessService, ClientVisibility clientVisibility,
                                   PostRepository postRepository, PostClientDecisionRepository decisionRepository) {
        this.accessService = accessService;
        this.clientVisibility = clientVisibility;
        this.postRepository = postRepository;
        this.decisionRepository = decisionRepository;
    }

    @Transactional(readOnly = true)
    public ContentAnalytics forMonth(SecurityUser currentUser, YearMonth month, UUID clientId) {
        accessService.requireView(currentUser, AppSection.ANALYTICS);
        UUID tenantId = TenantContext.currentTenantId();
        List<Client> clients = clientId != null
                ? List.of(clientVisibility.findVisibleOrThrow(currentUser, clientId))
                : clientVisibility.visibleClients(currentUser);
        Collection<UUID> clientIds = clients.stream().map(Client::getId).toList();
        List<Post> posts = clientIds.isEmpty() ? List.of()
                : postRepository.findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                        tenantId, clientIds, month.atDay(1), month.atEndOfMonth());
        Map<UUID, List<ClientDecision>> decisions = posts.isEmpty() ? Map.of()
                : decisionRepository.findByOwnerIdAndPostIdInOrderByDecidedAtAsc(tenantId,
                                posts.stream().map(Post::getId).toList()).stream()
                        .collect(Collectors.groupingBy(PostClientDecision::getPostId, LinkedHashMap::new,
                                Collectors.mapping(PostClientDecision::getDecision, Collectors.toList())));

        Map<String, Integer> byType = new LinkedHashMap<>();
        for (PostType type : PostType.values()) {
            int count = (int) posts.stream().filter(post -> post.getType() == type).count();
            if (count > 0) {
                byType.put(type.name(), count);
            }
        }
        Map<UUID, String> names = clients.stream().collect(Collectors.toMap(Client::getId, Client::getName));
        List<ClientRow> byClient = new ArrayList<>();
        posts.stream().collect(Collectors.groupingBy(Post::getClientId, LinkedHashMap::new, Collectors.toList()))
                .forEach((id, clientPosts) -> byClient.add(new ClientRow(id.toString(),
                        names.getOrDefault(id, clientPosts.get(0).getClientName()), counts(clientPosts, decisions))));
        byClient.sort((a, b) -> Integer.compare(b.counts().planned(), a.counts().planned()));

        List<PublishedPost> published = posts.stream()
                .filter(post -> post.getStatus() == PostStatus.PUBLISHED)
                .map(post -> new PublishedPost(post.getScheduledDate(), post.getTitle(), post.getType().name(),
                        post.getPlatforms().stream().map(SocialPlatform::name).toList(),
                        names.getOrDefault(post.getClientId(), post.getClientName()), post.getRating()))
                .toList();

        return new ContentAnalytics(month.toString(), clientId == null ? null : clientId.toString(),
                counts(posts, decisions), byType, byClient, published);
    }

    static Counts counts(List<Post> posts, Map<UUID, List<ClientDecision>> decisions) {
        int published = 0;
        int inWork = 0;
        int rated = 0;
        int ratingSum = 0;
        int sent = 0;
        int firstTime = 0;
        int changes = 0;
        for (Post post : posts) {
            if (post.getStatus() == PostStatus.PUBLISHED) {
                published++;
            } else {
                inWork++;
            }
            if (post.getRating() != null) {
                rated++;
                ratingSum += post.getRating();
            }
            List<ClientDecision> answers = decisions.getOrDefault(post.getId(), List.of());
            if (!answers.isEmpty()) {
                sent++;
                if (answers.get(0) == ClientDecision.APPROVED) {
                    firstTime++;
                }
                if (answers.contains(ClientDecision.CHANGES_REQUESTED)) {
                    changes++;
                }
            }
        }
        BigDecimal average = rated == 0 ? null
                : BigDecimal.valueOf(ratingSum).divide(BigDecimal.valueOf(rated), 1, RoundingMode.HALF_UP);
        return new Counts(posts.size(), published, inWork, rated, average, sent, firstTime, changes);
    }
}
