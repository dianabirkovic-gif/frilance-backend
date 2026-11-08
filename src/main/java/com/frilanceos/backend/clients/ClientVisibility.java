package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * <em>Which</em> clients a member sees, once they are inside a section that
 * shows clients at all. Row scoping, not section access: {@code AccessService}
 * decides whether the Clients or Content tab opens, this decides how much of
 * it is theirs — FR-05's "SMM-спеціаліст бачить у списку лише прикріплених до
 * нього клієнтів", which FR-08 restates for the content plan ("SMM бачить у
 * контент-плані лише публікації прикріплених до нього клієнтів").
 *
 * <p>It lives here, in the clients module, and other modules go through it
 * rather than re-deriving the rule from {@code client_assignee} themselves —
 * one definition means the content plan cannot drift from the client list
 * about who may see what. This is the "call the owning module's service" half
 * of the module-boundary rule in CLAUDE.md.
 *
 * <p>Since V13 a client is staffed by a <em>set</em> of members, so "mine"
 * means "I am one of its assignees". Adding somebody to a client is therefore
 * an access-granting act, not merely a label — see
 * {@code ../freelance-all/new-requirements.md} #22.
 */
@Component
public class ClientVisibility {

    private final ClientRepository clientRepository;
    private final ClientAssigneeRepository clientAssigneeRepository;

    public ClientVisibility(ClientRepository clientRepository, ClientAssigneeRepository clientAssigneeRepository) {
        this.clientRepository = clientRepository;
        this.clientAssigneeRepository = clientAssigneeRepository;
    }

    @Transactional(readOnly = true)
    public List<Client> visibleClients(SecurityUser currentUser) {
        UUID tenantId = TenantContext.currentTenantId();
        if (RoleAccessPolicy.forRole(currentUser.getRole()).allClients()) {
            return clientRepository.findByOwnerId(tenantId);
        }
        List<UUID> clientIds = clientAssigneeRepository
                .findByOwnerIdAndUserId(tenantId, currentUser.getUserId())
                .stream()
                .map(ClientAssignee::getClientId)
                .toList();
        // findAllById on an empty list is a needless round trip, and some
        // drivers render `IN ()` as invalid SQL.
        if (clientIds.isEmpty()) {
            return List.of();
        }
        // Re-read through the tenant-filtered finder rather than findAllById:
        // the join rows are already tenant-scoped, but this keeps every client
        // the caller receives behind the same `ownerId` filter as every other
        // path, so one forgotten filter cannot become two.
        return clientRepository.findByOwnerIdAndIdIn(tenantId, clientIds);
    }

    /**
     * 404 rather than 403 for a client the member may not see — a 403 would
     * confirm that a client with that id exists in the tenant.
     */
    @Transactional(readOnly = true)
    public Client findVisibleOrThrow(SecurityUser currentUser, UUID clientId) {
        Client client = clientRepository.findById(clientId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .filter(candidate -> isVisible(currentUser, candidate))
                .orElseThrow(() -> ApiException.notFound("Client not found"));
        return client;
    }

    public boolean isVisible(SecurityUser currentUser, Client client) {
        return RoleAccessPolicy.forRole(currentUser.getRole()).allClients()
                || clientAssigneeRepository.existsByOwnerIdAndClientIdAndUserId(
                        client.getOwnerId(), client.getId(), currentUser.getUserId());
    }
}
