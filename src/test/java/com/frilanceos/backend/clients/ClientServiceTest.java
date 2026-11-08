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
import com.frilanceos.backend.clients.dto.ClientResponse.ClientListItemDto;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.PostRepository;
import com.frilanceos.backend.ledger.EventLogEntryRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ClientServiceTest {

    @Mock
    private ClientRepository clientRepository;
    @Mock
    private UserAccountRepository userAccountRepository;
    @Mock
    private PostRepository postRepository;
    @Mock
    private EventLogEntryRepository eventLogEntryRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;

    private ClientService clientService;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID smmUserId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // The real ClientVisibility over the mocked repository: row scoping is
        // the behaviour these tests assert, so stubbing it out would leave them
        // asserting nothing.
        clientService = new ClientService(clientRepository, clientAssigneeRepository, userAccountRepository,
                postRepository, eventLogEntryRepository, accessService,
                new ClientVisibility(clientRepository, clientAssigneeRepository));
        TenantContext.set(tenantId, tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /**
     * {@code Client.id} is only populated by Hibernate's UUID generator once
     * persisted (see {@code TenantScopedEntity}); these unit tests never
     * touch a repository, so set it the same way JPA would.
     */
    private Client sampleClient() {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", ClientStatus.ACTIVE, "Преміум",
                LocalDate.now().minusMonths(2), BigDecimal.valueOf(32000), "Наталія Вовк", "Засновниця",
                "+380501234567", "natalia@example.com", ClientStage.REPORT);
        setEntityId(client, UUID.randomUUID());
        return client;
    }

    @Test
    void ownerSeesAllClientsForTheTenant() {
        SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);
        when(clientRepository.findByOwnerId(tenantId)).thenReturn(List.of(sampleClient()));
        when(postRepository.findFirstByOwnerIdAndClientIdAndScheduledDateGreaterThanEqualOrderByScheduledDateAsc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(eventLogEntryRepository.findByOwnerIdAndClientIdOrderByOccurredAtDesc(any(), any(), any()))
                .thenReturn(List.of());

        List<ClientListItemDto> result = clientService.listClients(owner);

        assertThat(result).hasSize(1);
        verify(clientRepository).findByOwnerId(tenantId);
        verify(clientRepository, never()).findByOwnerIdAndIdIn(any(), any());
        verify(clientAssigneeRepository, never()).findByOwnerIdAndUserId(any(), any());
    }

    /**
     * The two checks are independent (see ClientService's Javadoc): the grant
     * let this SMM open the section at all, and FR-05's role scoping is what
     * narrows the rows to the ones assigned to them.
     */
    @Test
    void smmOnlySeesClientsAssignedToThem() {
        SecurityUser smm = new SecurityUser(smmUserId, tenantId, Role.SMM);
        Client assigned = sampleClient();
        when(clientAssigneeRepository.findByOwnerIdAndUserId(tenantId, smmUserId))
                .thenReturn(List.of(new ClientAssignee(tenantId, assigned.getId(), smmUserId)));
        when(clientRepository.findByOwnerIdAndIdIn(tenantId, List.of(assigned.getId())))
                .thenReturn(List.of(assigned));
        when(postRepository.findFirstByOwnerIdAndClientIdAndScheduledDateGreaterThanEqualOrderByScheduledDateAsc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(eventLogEntryRepository.findByOwnerIdAndClientIdOrderByOccurredAtDesc(any(), any(), any()))
                .thenReturn(List.of());

        List<ClientListItemDto> result = clientService.listClients(smm);

        assertThat(result).hasSize(1);
        verify(clientAssigneeRepository).findByOwnerIdAndUserId(tenantId, smmUserId);
        verify(clientRepository, never()).findByOwnerId(any());
    }

    /**
     * Deleting is gated on the member's CLIENTS grant now, not on their role
     * (requirement #10) — an SMM the owner gave FULL may delete, and the PM in
     * the next test may not without it.
     */
    @Test
    void aReadOnlyClientsGrantCannotDeleteAClient() {
        SecurityUser pm = new SecurityUser(UUID.randomUUID(), tenantId, Role.PROJECT_MANAGER);
        doThrow(ApiException.forbidden("Read-only access to clients"))
                .when(accessService).requireEdit(pm, AppSection.CLIENTS);

        assertThatThrownBy(() -> clientService.deleteClient(pm, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus().value()).isEqualTo(403));

        verify(clientRepository, never()).delete(any());
    }

    @Test
    void ownerCanDeleteAClient() {
        SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);
        Client client = sampleClient();
        UUID clientId = UUID.randomUUID();
        setEntityId(client, clientId);
        when(clientRepository.findById(clientId)).thenReturn(Optional.of(client));

        clientService.deleteClient(owner, clientId);

        verify(clientRepository).delete(client);
    }

    private void setEntityId(Client client, UUID id) {
        ReflectionTestUtils.setField(client, "id", id);
    }
}
