package com.frilanceos.backend.clients;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Every finder filters by {@code ownerId} — the tenant rule in this repo's
 * CLAUDE.md. That is necessary but not sufficient for the clients module:
 * *which* clients of the tenant a given member may see is
 * {@link ClientVisibility}'s answer, not a repository's. Callers outside this
 * package should go through that class rather than reach for a finder here —
 * the dashboard's "Потребують уваги" panel read a status finder directly and
 * showed an SMM the names and latest activity of accounts they could not open.
 */
public interface ClientRepository extends JpaRepository<Client, UUID> {

    List<Client> findByOwnerId(UUID ownerId);

    /** The tenant's clients narrowed to a set of ids — see ClientVisibility. */
    List<Client> findByOwnerIdAndIdIn(UUID ownerId, Collection<UUID> ids);

    long countByOwnerId(UUID ownerId);

    /** Clients linked to a Meta ad account, across tenants: the daily Meta import's read. */
    List<Client> findByMetaAdAccountIdIsNotNull();

    /** The archive cleanup's daily read, across tenants: archived clients whose data is still kept. */
    List<Client> findByStatusAndArchivedAtBeforeAndArchiveClearedAtIsNull(ClientStatus status, java.time.Instant before);
}
