package com.frilanceos.backend.clients;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every finder carries {@code ownerId} — the tenant rule in this repo's CLAUDE.md. */
public interface ClientLinkRepository extends JpaRepository<ClientLink, UUID> {

    List<ClientLink> findByOwnerIdAndClientIdOrderByCreatedAtDesc(UUID ownerId, UUID clientId);

    void deleteByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    Optional<ClientLink> findByOwnerIdAndClientIdAndId(UUID ownerId, UUID clientId, UUID id);

    long countByOwnerIdAndClientId(UUID ownerId, UUID clientId);
}
