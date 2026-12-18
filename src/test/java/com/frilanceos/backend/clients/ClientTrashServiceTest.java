package com.frilanceos.backend.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.EmptyTrashResultDto;
import com.frilanceos.backend.clients.dto.ClientTrashResponse.TrashDto;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.targets.TargetCreativeService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** The trash's rules as plain service logic over mockable repositories — no Docker needed. */
@ExtendWith(MockitoExtension.class)
class ClientTrashServiceTest {

    private static final int RETENTION_DAYS = 30;

    @Mock
    private ClientRepository clientRepository;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;
    @Mock
    private TrashedClientRepository trashedClientRepository;
    @Mock
    private ClientAttachmentsService clientAttachmentsService;
    @Mock
    private TargetCreativeService targetCreativeService;
    @Mock
    private com.frilanceos.backend.contentplan.PostMediaService postMediaService;
    @Mock
    private PostRepository postRepository;
    @Mock
    private UserAccountRepository userAccountRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private PlatformTransactionManager transactionManager;

    private ClientTrashService service;

    private final UUID tenantId = UUID.randomUUID();
    private final SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);

    @BeforeEach
    void setUp() {
        service = new ClientTrashService(new ClientVisibility(clientRepository, clientAssigneeRepository),
                trashedClientRepository, clientAttachmentsService, targetCreativeService, postRepository,
                postMediaService, userAccountRepository, accessService, transactionManager, RETENTION_DAYS);
        TenantContext.set(tenantId, tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Client activeClient() {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.BRIEF);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        return client;
    }

    private TrashedClient trashed(UUID ownerId, Instant deletedAt) {
        TrashedClient client = BeanUtils.instantiateClass(TrashedClient.class);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(client, "ownerId", ownerId);
        ReflectionTestUtils.setField(client, "name", "Старий клієнт");
        ReflectionTestUtils.setField(client, "deletedAt", deletedAt);
        return client;
    }

    private static ApiException thrown(Throwable t) {
        assertThat(t).isInstanceOf(ApiException.class);
        return (ApiException) t;
    }

    // ---- Moving to the trash ----

    @Test
    void movingToTheTrashOnlyMarksTheClientAndTouchesNothingElse() {
        Client client = activeClient();
        when(clientRepository.findById(client.getId())).thenReturn(Optional.of(client));

        service.moveToTrash(owner, client.getId());

        assertThat(ReflectionTestUtils.getField(client, "deletedAt")).isNotNull();
        assertThat(ReflectionTestUtils.getField(client, "deletedById")).isEqualTo(owner.getUserId());
        // Reversible means nothing is erased: no bytes, no posts, no rows.
        verify(clientAttachmentsService, never()).deleteStoredFilesOf(any(), any());
        verify(targetCreativeService, never()).deleteStoredFilesOf(any(), any());
        verify(postRepository, never()).deleteByOwnerIdAndClientId(any(), any());
        verify(clientRepository, never()).delete(any());
    }

    /** Deleting is the owner's, however much of Clients the member was granted. */
    @Test
    void aMemberWithAClientsEditGrantCannotDeleteOrRestoreOrPurge() {
        SecurityUser smm = new SecurityUser(UUID.randomUUID(), tenantId, Role.SMM);
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service.moveToTrash(smm, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.restore(smm, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.purge(smm, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.list(smm))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.emptyTrash(smm))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(accessService, never()).requireView(any(), any());
    }

    @Test
    void aReadOnlyClientsGrantCannotDelete() {
        SecurityUser pm = new SecurityUser(UUID.randomUUID(), tenantId, Role.PROJECT_MANAGER);
        doThrow(ApiException.forbidden("Read-only access to clients"))
                .when(accessService).requireEdit(pm, AppSection.CLIENTS);

        assertThatThrownBy(() -> service.moveToTrash(pm, UUID.randomUUID()))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    /** A client already in the trash is not visible, so it cannot be "deleted" a second time. */
    @Test
    void aClientInTheTrashCannotBeMovedThereAgain() {
        UUID id = UUID.randomUUID();
        when(clientRepository.findById(id)).thenReturn(Optional.empty()); // the entity filters it out

        assertThatThrownBy(() -> service.moveToTrash(owner, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ---- Listing ----

    @Test
    void theTrashSaysWhenEachClientWillBePurged() {
        Instant deletedAt = Instant.parse("2026-11-01T10:00:00Z");
        TrashedClient client = trashed(tenantId, deletedAt);
        when(trashedClientRepository.findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(tenantId))
                .thenReturn(List.of(client));

        TrashDto trash = service.list(owner);

        assertThat(trash.retentionDays()).isEqualTo(RETENTION_DAYS);
        assertThat(trash.clients()).hasSize(1);
        assertThat(trash.clients().get(0).purgeAt()).isEqualTo(deletedAt.plus(Duration.ofDays(RETENTION_DAYS)));
        assertThat(trash.clients().get(0).name()).isEqualTo("Старий клієнт");
    }

    // ---- Restoring ----

    @Test
    void restoringClearsTheDeletionAndNothingElse() {
        TrashedClient client = trashed(tenantId, Instant.now());
        when(trashedClientRepository.findByOwnerIdAndIdAndDeletedAtIsNotNull(tenantId, client.getId()))
                .thenReturn(Optional.of(client));

        service.restore(owner, client.getId());

        assertThat(client.getDeletedAt()).isNull();
        verify(postRepository, never()).deleteByOwnerIdAndClientId(any(), any());
        verify(trashedClientRepository, never()).delete(any());
    }

    @Test
    void restoringSomethingNotInTheTrashIsNotFound() {
        UUID id = UUID.randomUUID();
        when(trashedClientRepository.findByOwnerIdAndIdAndDeletedAtIsNotNull(tenantId, id))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.restore(owner, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ---- Deleting for good ----

    /** What the database cannot cascade — bytes and posts — is removed by hand, then the row. */
    @Test
    void purgingRemovesTheBytesThePostsAndTheRow() {
        TrashedClient client = trashed(tenantId, Instant.now());
        when(trashedClientRepository.findByOwnerIdAndIdAndDeletedAtIsNotNull(tenantId, client.getId()))
                .thenReturn(Optional.of(client));

        service.purge(owner, client.getId());

        verify(clientAttachmentsService).deleteStoredFilesOf(tenantId, client.getId());
        verify(targetCreativeService).deleteStoredFilesOf(tenantId, client.getId());
        verify(postRepository).deleteByOwnerIdAndClientId(tenantId, client.getId());
        verify(trashedClientRepository).delete(client);
    }

    /** An active client has to go through the trash first: "permanent" on it is a 404, not a deletion. */
    @Test
    void anActiveClientCannotBePurgedDirectly() {
        UUID id = UUID.randomUUID();
        when(trashedClientRepository.findByOwnerIdAndIdAndDeletedAtIsNotNull(tenantId, id))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.purge(owner, id))
                .satisfies(t -> assertThat(thrown(t).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(trashedClientRepository, never()).delete(any());
    }

    @Test
    void emptyingTheTrashPurgesEveryTrashedClientOfTheTenant() {
        TrashedClient a = trashed(tenantId, Instant.now());
        TrashedClient b = trashed(tenantId, Instant.now());
        when(trashedClientRepository.findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(tenantId))
                .thenReturn(List.of(a, b));

        EmptyTrashResultDto result = service.emptyTrash(owner);

        assertThat(result.purged()).isEqualTo(2);
        verify(trashedClientRepository).delete(a);
        verify(trashedClientRepository).delete(b);
    }

    // ---- The daily purge ----

    @Test
    void theDailyPurgeDeletesWhatIsOlderThanTheRetentionAndKeepsAFailureFromStoppingTheRest() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(RETENTION_DAYS));
        TrashedClient bad = trashed(UUID.randomUUID(), cutoff.minusSeconds(60));
        TrashedClient good = trashed(UUID.randomUUID(), cutoff.minusSeconds(120));
        when(trashedClientRepository.findByDeletedAtBefore(cutoff)).thenReturn(List.of(bad, good));
        when(trashedClientRepository.findById(bad.getId())).thenReturn(Optional.of(bad));
        when(trashedClientRepository.findById(good.getId())).thenReturn(Optional.of(good));
        doThrow(new IllegalStateException("disk error"))
                .when(clientAttachmentsService).deleteStoredFilesOf(bad.getOwnerId(), bad.getId());

        int purged = service.purgeOlderThan(cutoff);

        assertThat(purged).isEqualTo(1);
        verify(trashedClientRepository).delete(good);
        verify(trashedClientRepository, never()).delete(bad);
    }

    /** Restored between the listing and the purge: it is no longer deleted, so it must be left alone. */
    @Test
    void theDailyPurgeSkipsAClientRestoredInTheMeantime() {
        Instant cutoff = Instant.now();
        TrashedClient client = trashed(tenantId, cutoff.minusSeconds(60));
        when(trashedClientRepository.findByDeletedAtBefore(cutoff)).thenReturn(List.of(client));
        client.restore();
        when(trashedClientRepository.findById(client.getId())).thenReturn(Optional.of(client));

        service.purgeOlderThan(cutoff);

        verify(trashedClientRepository, never()).delete(any());
        verify(postRepository, never()).deleteByOwnerIdAndClientId(any(), any());
    }
}
