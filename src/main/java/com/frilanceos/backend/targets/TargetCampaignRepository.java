package com.frilanceos.backend.targets;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TargetCampaignRepository extends JpaRepository<TargetCampaign, UUID> {

    /** Campaigns of the clients this member may see — never every client of the tenant unless established first. */
    List<TargetCampaign> findByOwnerIdAndClientIdIn(UUID ownerId, Collection<UUID> clientIds);

    java.util.Optional<TargetCampaign> findByOwnerIdAndMetaCampaignId(UUID ownerId, String metaCampaignId);
}
