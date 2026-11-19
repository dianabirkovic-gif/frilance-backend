package com.frilanceos.backend.clients;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Reads only deleted clients — every finder says {@code DeletedAtIsNotNull}, and all but the
 * purge's carry the tenant. Reached only through {@link ClientTrashService}, which holds the
 * owner-only rule.
 */
public interface TrashedClientRepository extends JpaRepository<TrashedClient, UUID> {

    List<TrashedClient> findByOwnerIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(UUID ownerId);

    Optional<TrashedClient> findByOwnerIdAndIdAndDeletedAtIsNotNull(UUID ownerId, UUID id);

    /**
     * Across tenants, on purpose: the daily purge is the system's housekeeping, not a request
     * made by a member. Not reachable from any endpoint.
     */
    List<TrashedClient> findByDeletedAtBefore(Instant cutoff);
}
