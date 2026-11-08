package com.frilanceos.backend.clients;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Every method filters by {@code ownerId} — see the tenant-isolation section
 * of this repo's CLAUDE.md. A missing filter here is a data-leak bug: this
 * table is what decides who may see a client at all.
 */
public interface ClientAssigneeRepository extends JpaRepository<ClientAssignee, UUID> {

    List<ClientAssignee> findByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    /** The staffing of several clients at once, so a list screen is one query. */
    List<ClientAssignee> findByOwnerIdAndClientIdIn(UUID ownerId, Collection<UUID> clientIds);

    /** FR-05's row scoping: the clients this member is staffed on. */
    List<ClientAssignee> findByOwnerIdAndUserId(UUID ownerId, UUID userId);

    boolean existsByOwnerIdAndClientIdAndUserId(UUID ownerId, UUID clientId, UUID userId);

    void deleteByOwnerIdAndClientId(UUID ownerId, UUID clientId);
}
