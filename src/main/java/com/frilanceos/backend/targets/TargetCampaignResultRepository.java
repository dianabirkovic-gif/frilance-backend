package com.frilanceos.backend.targets;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TargetCampaignResultRepository extends JpaRepository<TargetCampaignResult, UUID> {

    List<TargetCampaignResult> findByOwnerIdAndCampaignIdIn(UUID ownerId, Collection<UUID> campaignIds);

    List<TargetCampaignResult> findByOwnerIdAndCampaignIdInAndPeriodToBetween(
            UUID ownerId, Collection<UUID> campaignIds, LocalDate from, LocalDate to);

    List<TargetCampaignResult> findByOwnerIdAndCampaignIdOrderByPeriodToDesc(UUID ownerId, UUID campaignId);

    Optional<TargetCampaignResult> findByOwnerIdAndCampaignIdAndId(UUID ownerId, UUID campaignId, UUID id);
}
