package com.frilanceos.backend.targets;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TargetCreativeRepository extends JpaRepository<TargetCreative, UUID> {

    List<TargetCreative> findByOwnerIdAndClientIdInOrderByCreatedAtDesc(UUID ownerId, Collection<UUID> clientIds);

    List<TargetCreative> findByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    void deleteByOwnerIdAndClientId(UUID ownerId, UUID clientId);
}
