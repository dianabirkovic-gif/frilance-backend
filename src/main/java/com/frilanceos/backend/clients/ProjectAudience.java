package com.frilanceos.backend.clients;

import com.frilanceos.backend.auth.UserAccount;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Who is "on a project" for Telegram notices (Diana, Dec 23: each person gets only what concerns
 * the clients they work on). The people staffed on a client are on it. The account owner is on
 * every client while «Усі клієнти» is on in her Telegram settings (the default), otherwise only on
 * the clients she staffed herself on. Seeing all clients in the app (a project manager) does not
 * put anyone on a project: that is about what they may open, not what they are told about.
 */
@Component
public class ProjectAudience {

    private final ClientAssigneeRepository assigneeRepository;
    private final ClientRepository clientRepository;

    public ProjectAudience(ClientAssigneeRepository assigneeRepository, ClientRepository clientRepository) {
        this.assigneeRepository = assigneeRepository;
        this.clientRepository = clientRepository;
    }

    /** The people staffed on one client. */
    public Set<UUID> staffedOn(UUID tenantId, UUID clientId) {
        return assigneeRepository.findByOwnerIdAndClientId(tenantId, clientId).stream()
                .map(ClientAssignee::getUserId)
                .collect(Collectors.toSet());
    }

    /** Whether {@code account} hears about {@code clientId}, given who is staffed on it. */
    public boolean onProject(UserAccount account, UUID tenantId, Set<UUID> staffed) {
        if (account.getId().equals(tenantId) && account.isTgAllClients()) {
            return true;
        }
        return staffed.contains(account.getId());
    }

    /** Every client {@code account} hears about. */
    public Set<UUID> clientsOf(UserAccount account) {
        UUID tenantId = account.tenantId();
        if (account.getId().equals(tenantId) && account.isTgAllClients()) {
            return clientRepository.findByOwnerId(tenantId).stream().map(Client::getId).collect(Collectors.toSet());
        }
        return assigneeRepository.findByOwnerIdAndUserId(tenantId, account.getId()).stream()
                .map(ClientAssignee::getClientId)
                .collect(Collectors.toSet());
    }
}
