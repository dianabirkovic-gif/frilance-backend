package com.frilanceos.backend.clients;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Every finder carries {@code ownerId} — the tenant rule in this repo's CLAUDE.md. */
public interface ClientMonthMarkRepository extends JpaRepository<ClientMonthMark, UUID> {

    List<ClientMonthMark> findByOwnerIdAndClientIdAndCycleStart(UUID ownerId, UUID clientId, LocalDate cycleStart);

    Optional<ClientMonthMark> findByOwnerIdAndClientIdAndCycleStartAndItemKey(
            UUID ownerId, UUID clientId, LocalDate cycleStart, String itemKey);
}
