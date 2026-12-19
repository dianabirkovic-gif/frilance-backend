package com.frilanceos.backend.clientwork;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientRequestRepository extends JpaRepository<ClientRequest, UUID> {

    List<ClientRequest> findByOwnerIdAndClientIdOrderByCreatedAtDesc(UUID ownerId, UUID clientId);

    List<ClientRequest> findByOwnerIdAndClientIdInAndStatusIn(UUID ownerId, Collection<UUID> clientIds,
                                                             Collection<ClientRequestStatus> statuses);

    long countByOwnerIdAndClientIdAndStatus(UUID ownerId, UUID clientId, ClientRequestStatus status);
}
