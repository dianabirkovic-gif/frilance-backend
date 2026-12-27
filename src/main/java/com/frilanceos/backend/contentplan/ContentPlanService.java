package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.storage.FileStorage;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.AgencyCheckDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.ContentPlanClientDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.ContentPlanDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostDto;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostMediaDto;
import com.frilanceos.backend.contentplan.dto.CreatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRatingRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostStatusRequest;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * FR-08: the publication calendar. Every query is scoped to
 * {@code TenantContext.currentTenantId()} — see this repo's CLAUDE.md
 * "Tenant isolation" before adding one that isn't.
 *
 * <p>Two checks apply to every call here and they answer different questions.
 * {@link AccessService} answers "may this member open / write in the Content
 * section at all" (the owner's per-member grant, requirement #10), while
 * {@link ClientVisibility} answers "whose posts are these" — FR-08's
 * acceptance criterion that an SMM sees only the publications of clients
 * assigned to them. A member with Content FULL still sees nothing outside
 * their own clients, and the rule is the clients module's to define, not
 * re-derived here.
 *
 * <p>A post's note is HTML written in the browser (#24), so every write runs it
 * through {@link PostNoteSanitizer} — never store what a client sent as markup
 * without it.
 */
@Service
public class ContentPlanService {

    /** Tagged for the UI, which must say this in Ukrainian rather than echo the message above. */
    static final String COMPLETED_CLIENT_CODE = "CLIENT_COMPLETED";

    private final PostRepository postRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;
    private final FileStorage fileStorage;

    private final AgencyCheckService agencyCheck;
    private final PostAgencyCheckRepository checkRepository;
    private final ApplicationEventPublisher events;

    public ContentPlanService(PostRepository postRepository, ClientVisibility clientVisibility,
                               AccessService accessService, UserAccountRepository userAccountRepository,
                               FileStorage fileStorage, AgencyCheckService agencyCheck,
                               PostAgencyCheckRepository checkRepository, ApplicationEventPublisher events) {
        this.agencyCheck = agencyCheck;
        this.checkRepository = checkRepository;
        this.events = events;
        this.fileStorage = fileStorage;
        this.postRepository = postRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.userAccountRepository = userAccountRepository;
    }

    /**
     * One month of the plan. {@code clientId} narrows it to a single client;
     * without one the member gets every client they can see, which is what
     * the freelancer with three clients actually wants to look at.
     */
    @Transactional(readOnly = true)
    public ContentPlanDto getPlan(SecurityUser currentUser, UUID clientId, String month) {
        accessService.requireView(currentUser, AppSection.CONTENT);
        YearMonth yearMonth = parseMonth(month);

        List<Client> clients = clientVisibility.visibleClients(currentUser).stream()
                .sorted(Comparator.comparing(Client::getName))
                .toList();

        Set<UUID> queriedClientIds = clientId != null
                // Resolved through the same visibility rule, so an id from
                // outside the member's clients 404s instead of returning an
                // empty month that reads as "nothing planned".
                ? Set.of(clientVisibility.findVisibleOrThrow(currentUser, clientId).getId())
                : clients.stream().map(Client::getId).collect(Collectors.toSet());

        List<Post> posts = queriedClientIds.isEmpty()
                ? List.of()
                : postRepository.findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
                        TenantContext.currentTenantId(), queriedClientIds,
                        yearMonth.atDay(1), yearMonth.atEndOfMonth());

        long published = posts.stream().filter(post -> post.getStatus() == PostStatus.PUBLISHED).count();

        return new ContentPlanDto(
                yearMonth.toString(),
                clientId != null ? clientId.toString() : null,
                clients.stream()
                        .map(client -> new ContentPlanClientDto(client.getId().toString(), client.getName(),
                                isCompleted(client)))
                        .toList(),
                posts.size(),
                (int) published,
                posts.stream().map(ContentPlanService::toDto).toList(),
                new AgencyCheckDto(agencyCheck.isOn(currentUser.getTenantId()),
                        agencyCheck.checkableTypes(currentUser).stream().map(Enum::name).toList()));
    }

    /**
     * A completed client takes no new posts — see
     * {@code ../freelance-all/new-requirements.md} #23. The rule is a property
     * of the client, not of who is asking, so it applies to the tenant owner
     * exactly as it does to a member: there is no override.
     *
     * <p>Only creation is refused. Posts already on the client stay editable,
     * publishable and rateable, because the plan that ran before the
     * cooperation ended is a record of what happened and archiving must not
     * freeze it half-finished.
     */
    @Transactional
    public PostDto createPost(SecurityUser currentUser, CreatePostRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, request.clientId());
        if (isCompleted(client)) {
            throw ApiException.badRequest("Cannot plan a post for a completed client")
                    .withCode(COMPLETED_CLIENT_CODE);
        }

        PostStatus status = request.status() != null ? request.status() : PostStatus.DRAFT;
        guardStatus(currentUser, request.type(), PostStatus.DRAFT, status);
        Post post = new Post(
                TenantContext.currentTenantId(),
                client.getId(),
                client.getName(),
                request.type(),
                request.title().trim(),
                request.scheduledDate(),
                status,
                currentUser.getUserId(),
                authorNameOf(currentUser),
                PostNoteSanitizer.sanitize(request.note()));
        post.setPlatforms(request.platforms());
        post.setCaption(request.caption());
        postRepository.save(post);
        announceIfSentForCheck(currentUser, post, PostStatus.DRAFT);
        announceTeamActivity(currentUser, post, TeamActivityEvents.Kind.CREATED);
        return toDto(post);
    }

    @Transactional
    public PostDto updatePost(SecurityUser currentUser, UUID postId, UpdatePostRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        // Re-resolved rather than trusted: moving a post to a client the
        // member can't see would hand it to someone else's plan and take it
        // out of their own reach in the same write.
        Client client = clientVisibility.findVisibleOrThrow(currentUser, request.clientId());

        PostStatus before = post.getStatus();
        guardStatus(currentUser, request.type(), before, request.status());
        post.update(client.getId(), client.getName(), request.type(), request.title().trim(),
                request.scheduledDate(), request.status(), PostNoteSanitizer.sanitize(request.note()));
        post.setPlatforms(request.platforms());
        post.setCaption(request.caption());
        announceIfSentForCheck(currentUser, post, before);
        return toDto(post);
    }

    @Transactional
    public PostDto updateStatus(SecurityUser currentUser, UUID postId, UpdatePostStatusRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        PostStatus before = post.getStatus();
        guardStatus(currentUser, post.getType(), before, request.status());
        post.updateStatus(request.status());
        announceIfSentForCheck(currentUser, post, before);
        return toDto(post);
    }

    /** Drag and drop in the plan: the post keeps everything, its status and the client's answers included. */
    @Transactional
    public PostDto movePost(SecurityUser currentUser, UUID postId, com.frilanceos.backend.contentplan.dto.MovePostRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        post.moveTo(request.scheduledDate());
        return toDto(post);
    }

    public record CheckRequest(String decision, String comment) {
    }

    public record CheckDto(String decision, String comment, String by, java.time.Instant at) {
    }

    /**
     * «Перевірка в агенції»: the owner or a project manager who checks this format sends the
     * content on to the client's cabinet, or returns it to the author with what to change.
     */
    @Transactional
    public PostDto check(SecurityUser currentUser, UUID postId, CheckRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        if (post.getStatus() != PostStatus.CHECK) {
            throw ApiException.conflict("This post is not waiting for a check").withCode("NOT_IN_CHECK");
        }
        if (!agencyCheck.canCheck(currentUser, post.getType())) {
            throw ApiException.forbidden("You don't check this format").withCode("NOT_A_CHECKER");
        }
        boolean approve = "APPROVE".equals(request.decision());
        if (!approve && !"RETURN".equals(request.decision())) {
            throw ApiException.badRequest("Approve or return");
        }
        String comment = request.comment() == null || request.comment().isBlank() ? null : request.comment().strip();
        if (!approve && comment == null) {
            throw ApiException.badRequest("Say what to change").withCode("COMMENT_REQUIRED");
        }
        if (comment != null && comment.length() > 2000) {
            throw ApiException.badRequest("Comment is too long");
        }
        String checkerName = authorNameOf(currentUser);
        post.updateStatus(approve ? PostStatus.REVIEW : PostStatus.DRAFT);
        checkRepository.save(new PostAgencyCheck(post.getOwnerId(), post.getId(),
                approve ? PostAgencyCheck.Decision.APPROVED : PostAgencyCheck.Decision.RETURNED, comment,
                currentUser.getUserId(), checkerName, java.time.Instant.now()));
        if (approve) {
            events.publishEvent(new PostAwaitingClientEvent(post.getOwnerId(), post.getId()));
            announceTeamActivity(currentUser, post, TeamActivityEvents.Kind.SENT_TO_CLIENT);
        }
        events.publishEvent(new ContentCheckEvents.Checked(post.getOwnerId(), post.getId(), post.getType(),
                post.getTitle(), post.getClientName(), post.getAuthorId(), currentUser.getUserId(), checkerName,
                approve, comment));
        return toDto(post);
    }

    /** Every check of this post in the agency, oldest first. Team only. */
    @Transactional(readOnly = true)
    public List<CheckDto> checks(SecurityUser currentUser, UUID postId) {
        accessService.requireView(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        return checkRepository.findByOwnerIdAndPostIdOrderByCheckedAtAsc(post.getOwnerId(), post.getId()).stream()
                .map(row -> new CheckDto(row.getDecision().name(), row.getComment(), row.getCheckedByName(),
                        row.getCheckedAt()))
                .toList();
    }

    /**
     * With the agency check on, only a checker of that format may put content in front of the
     * client; everyone sends it «На перевірку» instead. Without an agency there is no such step.
     */
    private void guardStatus(SecurityUser currentUser, PostType type, PostStatus from, PostStatus to) {
        if (to == null || to == from) {
            return;
        }
        boolean on = agencyCheck.isOn(currentUser.getTenantId());
        if (to == PostStatus.CHECK && !on) {
            throw ApiException.badRequest("This account has no check in the agency").withCode("CHECK_OFF");
        }
        if (to == PostStatus.REVIEW && on && !agencyCheck.canCheck(currentUser, type)) {
            throw ApiException.forbidden("Send it to the agency check first").withCode("CHECK_REQUIRED");
        }
    }

    /** The owner's own moves need no notice; a team member's go to her Telegram. */
    private void announceTeamActivity(SecurityUser currentUser, Post post, TeamActivityEvents.Kind kind) {
        if (currentUser.getUserId().equals(post.getOwnerId())) {
            return;
        }
        events.publishEvent(new TeamActivityEvents.PostActivity(post.getOwnerId(), post.getId(), kind, post.getType(),
                post.getTitle(), post.getClientId(), post.getClientName(), post.getScheduledDate(),
                currentUser.getUserId(), authorNameOf(currentUser)));
    }

    private void announceIfSentForCheck(SecurityUser currentUser, Post post, PostStatus before) {
        if (post.getStatus() != before && post.getStatus() == PostStatus.REVIEW) {
            events.publishEvent(new PostAwaitingClientEvent(post.getOwnerId(), post.getId()));
            announceTeamActivity(currentUser, post, TeamActivityEvents.Kind.SENT_TO_CLIENT);
        } else if (post.getStatus() != before && post.getStatus() == PostStatus.PUBLISHED) {
            announceTeamActivity(currentUser, post, TeamActivityEvents.Kind.PUBLISHED);
        }
        if (post.getStatus() == PostStatus.CHECK && before != PostStatus.CHECK) {
            events.publishEvent(new ContentCheckEvents.SentForCheck(post.getOwnerId(), post.getId(), post.getType(),
                    post.getTitle(), post.getClientId(), post.getClientName(), currentUser.getUserId(),
                    authorNameOf(currentUser)));
        }
    }

    /**
     * FR-08 rates "публікації" — what a post achieved once it ran. Rating one
     * that hasn't been published yet would be a guess, and posts rated ≥ 2 are
     * fed to the AI report generator as evidence of what worked, so the
     * restriction protects the reports as much as the plan.
     */
    @Transactional
    public PostDto updateRating(SecurityUser currentUser, UUID postId, UpdatePostRatingRequest request) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        if (post.getStatus() != PostStatus.PUBLISHED) {
            throw ApiException.badRequest("Only a published post can be rated");
        }
        post.rate(request.rating());
        return toDto(post);
    }

    @Transactional
    public void deletePost(SecurityUser currentUser, UUID postId) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = findVisibleOrThrow(currentUser, postId);
        // The media rows go with the post (ON DELETE CASCADE); their bytes must go too.
        post.getMedia().forEach(media -> StoredFiles.deleteAfterCommit(fileStorage, media.getStorageKey()));
        postRepository.delete(post);
    }

    /**
     * A post is reachable when it belongs to this tenant <em>and</em> to a
     * client the member may see. 404 for both, like the clients module: a 403
     * on the second would confirm the post exists.
     */
    private Post findVisibleOrThrow(SecurityUser currentUser, UUID postId) {
        Post post = postRepository.findById(postId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Post not found"));
        try {
            clientVisibility.findVisibleOrThrow(currentUser, post.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Post not found");
        }
        return post;
    }

    /**
     * The display name to stamp on a new post. Read once, at creation: the
     * author is a historical fact, so a later rename does not rewrite what
     * somebody already published under. A principal with no account row left
     * (deleted mid-session) stamps no name rather than failing the write —
     * the post still carries the id.
     */
    private String authorNameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .map(UserAccount::getFullName)
                .orElse(null);
    }

    /**
     * «Завершено» on the client card is {@link ClientStatus#ARCHIVED} — the
     * cooperation timeline's own name for that status. One reading of the
     * status, so the picker's flag and the write's refusal cannot disagree.
     */
    private static boolean isCompleted(Client client) {
        return client.getStatus() == ClientStatus.ARCHIVED;
    }

    private YearMonth parseMonth(String month) {
        if (month == null || month.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("Month must be in YYYY-MM format");
        }
    }

    static PostDto toDto(Post post) {
        return new PostDto(
                post.getId().toString(),
                post.getClientId().toString(),
                post.getClientName(),
                post.getType().name(),
                post.getTitle(),
                post.getScheduledDate(),
                post.getStatus().name(),
                post.getRating(),
                post.getAuthorId() != null ? post.getAuthorId().toString() : null,
                post.getAuthorName(),
                post.getNote(),
                post.getPlatforms().stream().map(Enum::name).toList(),
                post.getCaption(),
                post.getClientDecision() != null ? post.getClientDecision().name() : null,
                post.getClientComment(),
                post.getClientDecidedAt(),
                post.getClientDecidedBy(),
                post.getMedia().stream().map(ContentPlanService::toMediaDto).toList());
    }

    public static PostMediaDto toMediaDto(PostMedia media) {
        return new PostMediaDto(media.getId().toString(), media.getKind().name(), media.getOriginalName(),
                media.getContentType(), media.getSizeBytes());
    }
}
