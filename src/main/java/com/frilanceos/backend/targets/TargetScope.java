package com.frilanceos.backend.targets;

import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetClientDto;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * "Whose data is this" for the whole Таргет section: the clients the caller may
 * see, the picker built from them, and the rule that a completed client takes
 * nothing new. One place, so the board, the campaigns and the creatives cannot
 * drift apart on who sees what.
 */
@Component
class TargetScope {

    private final ClientVisibility clientVisibility;

    TargetScope(ClientVisibility clientVisibility) {
        this.clientVisibility = clientVisibility;
    }

    List<Client> visibleClients(SecurityUser user) {
        return clientVisibility.visibleClients(user).stream()
                .sorted(Comparator.comparing(Client::getName))
                .toList();
    }

    List<TargetClientDto> picker(List<Client> clients) {
        return clients.stream()
                .map(client -> new TargetClientDto(client.getId().toString(), client.getName(), isCompleted(client)))
                .toList();
    }

    /**
     * The clients a query covers: the one asked for, or all the caller may see.
     * An id outside the caller's clients 404s rather than returning an empty
     * result that reads as "nothing there".
     */
    Set<UUID> queriedClientIds(SecurityUser user, UUID clientId, List<Client> visible) {
        return clientId != null
                ? Set.of(clientVisibility.findVisibleOrThrow(user, clientId).getId())
                : visible.stream().map(Client::getId).collect(Collectors.toSet());
    }

    Client visibleClient(SecurityUser user, UUID clientId) {
        return clientVisibility.findVisibleOrThrow(user, clientId);
    }

    /** «Завершено» on the client card is {@link ClientStatus#ARCHIVED}. */
    static boolean isCompleted(Client client) {
        return client.getStatus() == ClientStatus.ARCHIVED;
    }
}
