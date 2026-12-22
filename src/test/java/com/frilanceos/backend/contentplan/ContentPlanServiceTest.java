package com.frilanceos.backend.contentplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStage;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostDto;
import com.frilanceos.backend.contentplan.dto.CreatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRatingRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostRequest;
import com.frilanceos.backend.contentplan.dto.UpdatePostStatusRequest;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The note's path through the service (#24), without a database. The
 * integration test proves it survives Postgres; this proves the service hands
 * the right thing to the entity in the first place — sanitized, and actually
 * set rather than dropped on the way past.
 */
@ExtendWith(MockitoExtension.class)
class ContentPlanServiceTest {

    @Mock
    private PostRepository postRepository;
    @Mock
    private ClientRepository clientRepository;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private UserAccountRepository userAccountRepository;
    @Mock
    private com.frilanceos.backend.common.storage.FileStorage fileStorage;
    @Mock
    private AgencyCheckService agencyCheck;
    @Mock
    private PostAgencyCheckRepository checkRepository;
    @Mock
    private org.springframework.context.ApplicationEventPublisher events;

    private ContentPlanService contentPlanService;

    private final UUID tenantId = UUID.randomUUID();
    private final SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);

    @BeforeEach
    void setUp() {
        contentPlanService = new ContentPlanService(postRepository,
                new ClientVisibility(clientRepository, clientAssigneeRepository), accessService,
                userAccountRepository, fileStorage, agencyCheck, checkRepository, events);
        TenantContext.set(tenantId, tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /**
     * Hibernate assigns the id on persist; the repository is a mock here, so
     * the save has to do it or {@code toDto} reads a null id.
     */
    private void stubPostSave() {
        when(postRepository.save(any(Post.class))).thenAnswer(invocation -> {
            Post post = invocation.getArgument(0);
            ReflectionTestUtils.setField(post, "id", UUID.randomUUID());
            return post;
        });
    }

    private Client visibleClient() {
        return visibleClient(ClientStatus.ACTIVE);
    }

    private Client visibleClient(ClientStatus status) {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", status,
                null, null, null, null, null, null, null, ClientStage.INTRO);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        when(clientRepository.findById(any())).thenReturn(Optional.of(client));
        return client;
    }

    private Post postOn(Client client) {
        Post post = new Post(tenantId, client.getId(), client.getName(), PostType.REELS, "Reels",
                LocalDate.now(), PostStatus.DRAFT, owner.getUserId(), "Власниця", "<p>Нотатка</p>");
        ReflectionTestUtils.setField(post, "id", UUID.randomUUID());
        when(postRepository.findById(post.getId())).thenReturn(Optional.of(post));
        return post;
    }

    // ---- Requirement #23: a completed (ARCHIVED) client takes no new posts ----
    // These live here rather than only in the Testcontainers integration test
    // because the rule is plain service logic over a mockable repository, and a
    // rule whose only proof needs Docker is unproven wherever Docker is absent.

    @Test
    void refusesToCreateAPostForACompletedClient() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);
        CreatePostRequest request = new CreatePostRequest(completed.getId(), PostType.REELS, "Reels",
                LocalDate.now(), null, null, null, null);

        assertThatThrownBy(() -> contentPlanService.createPost(owner, request))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> {
                    ApiException api = (ApiException) thrown;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    // Tagged so the drawer can say it in Ukrainian, not echo English.
                    assertThat(api.getCode()).isEqualTo(ContentPlanService.COMPLETED_CLIENT_CODE);
                });
        verify(postRepository, never()).save(any());
    }

    /**
     * The refusal is a property of the client, not of who is asking: the tenant
     * owner is the most privileged principal there is and gets the same answer.
     */
    @Test
    void refusesTheTenantOwnerToo() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);
        SecurityUser member = new SecurityUser(UUID.randomUUID(), tenantId, Role.SMM);
        CreatePostRequest request = new CreatePostRequest(completed.getId(), PostType.REELS, "Reels",
                LocalDate.now(), null, null, null, null);

        assertThatThrownBy(() -> contentPlanService.createPost(owner, request)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> contentPlanService.createPost(member, request)).isInstanceOf(ApiException.class);
        verify(postRepository, never()).save(any());
    }

    /**
     * The deliberate asymmetry (#23): only creation is refused. The plan that
     * ran while the cooperation was live stays writable, or archiving would
     * freeze it half-finished.
     */
    @Test
    void leavesEveryOtherWriteOnACompletedClientsPostsAlone() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);
        Post post = postOn(completed);

        contentPlanService.updatePost(owner, post.getId(), new UpdatePostRequest(completed.getId(),
                PostType.POST, "Перейменовано", LocalDate.now(), PostStatus.PUBLISHED, "<p>Нове</p>", null, null));
        assertThat(post.getTitle()).isEqualTo("Перейменовано");

        contentPlanService.updateRating(owner, post.getId(), new UpdatePostRatingRequest(3));
        assertThat(post.getRating()).isEqualTo(3);

        contentPlanService.updateStatus(owner, post.getId(), new UpdatePostStatusRequest(PostStatus.REVIEW));
        assertThat(post.getStatus()).isEqualTo(PostStatus.REVIEW);

        contentPlanService.deletePost(owner, post.getId());
        verify(postRepository).delete(post);
    }

    /** The note is not collateral damage of a status change or a rating. */
    @Test
    void keepsTheNoteThroughAStatusChangeAndARating() {
        Client client = visibleClient();
        Post post = postOn(client);

        contentPlanService.updateStatus(owner, post.getId(), new UpdatePostStatusRequest(PostStatus.PUBLISHED));
        assertThat(post.getNote()).isEqualTo("<p>Нотатка</p>");

        contentPlanService.updateRating(owner, post.getId(), new UpdatePostRatingRequest(2));
        assertThat(post.getNote()).isEqualTo("<p>Нотатка</p>");
    }

    @Test
    void storesTheNoteOnACreatedPost() {
        stubPostSave();
        Client client = visibleClient();
        CreatePostRequest request = new CreatePostRequest(client.getId(), PostType.REELS, "Reels про догляд",
                LocalDate.now(), null, "<p><strong>Бриф</strong> від клієнтки</p>", null, null);

        PostDto created = contentPlanService.createPost(owner, request);

        ArgumentCaptor<Post> saved = ArgumentCaptor.forClass(Post.class);
        verify(postRepository).save(saved.capture());
        assertThat(saved.getValue().getNote()).isEqualTo("<p><strong>Бриф</strong> від клієнтки</p>");
        assertThat(created.note()).isEqualTo("<p><strong>Бриф</strong> від клієнтки</p>");
    }

    @Test
    void sanitizesTheNoteBeforeItReachesTheEntity() {
        stubPostSave();
        Client client = visibleClient();
        CreatePostRequest request = new CreatePostRequest(client.getId(), PostType.POST, "Пост",
                LocalDate.now(), null, "<p onclick=\"steal()\">Бриф</p><script>alert(1)</script>", null, null);

        contentPlanService.createPost(owner, request);

        ArgumentCaptor<Post> saved = ArgumentCaptor.forClass(Post.class);
        verify(postRepository).save(saved.capture());
        assertThat(saved.getValue().getNote()).isEqualTo("<p>Бриф</p>");
    }

    @Test
    void editsAndClearsTheNoteOnAnExistingPost() {
        Client client = visibleClient();
        Post post = new Post(tenantId, client.getId(), client.getName(), PostType.REELS, "Reels",
                LocalDate.now(), PostStatus.DRAFT, owner.getUserId(), "Власниця", "<p>Старе</p>");
        UUID postId = UUID.randomUUID();
        ReflectionTestUtils.setField(post, "id", postId);
        when(postRepository.findById(postId)).thenReturn(Optional.of(post));

        PostDto edited = contentPlanService.updatePost(owner, postId, new UpdatePostRequest(client.getId(),
                PostType.REELS, "Reels", LocalDate.now(), PostStatus.REVIEW, "<p>Нове</p>", null, null));
        assertThat(edited.note()).isEqualTo("<p>Нове</p>");
        assertThat(post.getNote()).isEqualTo("<p>Нове</p>");

        // A PUT without a note is a post without one — the update is a full
        // replacement, like every other field on it.
        PostDto cleared = contentPlanService.updatePost(owner, postId, new UpdatePostRequest(client.getId(),
                PostType.REELS, "Reels", LocalDate.now(), PostStatus.REVIEW, null, null, null));
        assertThat(cleared.note()).isNull();
        assertThat(post.getNote()).isNull();
    }
}
