package com.frilanceos.backend.portal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientPortalLinkRepository extends JpaRepository<ClientPortalLink, UUID> {

    Optional<ClientPortalLink> findByToken(String token);

    List<ClientPortalLink> findByOwnerIdAndClientIdOrderByCreatedAtAsc(UUID ownerId, UUID clientId);

    Optional<ClientPortalLink> findByOwnerIdAndClientIdAndId(UUID ownerId, UUID clientId, UUID id);

    long countByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    long countByOwnerId(UUID ownerId);

    Optional<ClientPortalLink> findByTelegramLinkCode(String code);

    List<ClientPortalLink> findByTelegramChatId(Long chatId);

    List<ClientPortalLink> findByTelegramChatIdNotNull();
}
