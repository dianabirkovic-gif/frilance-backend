package com.frilanceos.backend.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventLogEntryRepository extends JpaRepository<EventLogEntry, UUID> {

    List<EventLogEntry> findByOwnerIdOrderByOccurredAtDesc(UUID ownerId, Pageable pageable);

    /** «Реєстр подій» for one month, newest first. */
    List<EventLogEntry> findByOwnerIdAndOccurredAtBetweenOrderByOccurredAtDesc(UUID ownerId, Instant from, Instant to,
                                                                              Pageable pageable);

    /** The client card's "Останні події" tab — one client's slice of the shared ledger. */
    List<EventLogEntry> findByOwnerIdAndClientIdOrderByOccurredAtDesc(UUID ownerId, UUID clientId, Pageable pageable);

    /** Events added by hand that start in a window, for «На сьогодні». */
    List<EventLogEntry> findByOwnerIdAndTagAndOccurredAtBetweenOrderByOccurredAtAsc(UUID ownerId, EventTag tag,
                                                                                  Instant from, Instant to);

    /** Events added by hand that start in this window and got no reminder yet, across all tenants. */
    List<EventLogEntry> findByTagAndRemindedAtIsNullAndOccurredAtBetweenOrderByOccurredAtAsc(EventTag tag,
                                                                                         Instant from, Instant to);

    /** A client's cabinet: the events the team chose to show them, from {@code from} on. */
    List<EventLogEntry> findTop5ByOwnerIdAndClientIdAndTagAndShowToClientIsTrueAndOccurredAtAfterOrderByOccurredAtAsc(
            UUID ownerId, UUID clientId, EventTag tag, Instant from);
}
