package com.frilanceos.backend.portal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientPortalLinkRepository extends JpaRepository<ClientPortalLink, UUID> {

    Optional<ClientPortalLink> findByToken(String token);

    Optional<ClientPortalLink> findByOwnerIdAndClientId(UUID ownerId, UUID clientId);
}
