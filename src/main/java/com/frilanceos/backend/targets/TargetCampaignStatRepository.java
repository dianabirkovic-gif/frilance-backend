package com.frilanceos.backend.targets;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TargetCampaignStatRepository extends JpaRepository<TargetCampaignStat, UUID> {

    List<TargetCampaignStat> findByOwnerIdAndCampaignIdIn(UUID ownerId, Collection<UUID> campaignIds);

    List<TargetCampaignStat> findByOwnerIdAndCampaignIdInAndStatDateBetween(
            UUID ownerId, Collection<UUID> campaignIds, LocalDate from, LocalDate to);

    List<TargetCampaignStat> findByOwnerIdAndCampaignIdOrderByStatDateDesc(UUID ownerId, UUID campaignId);

    Optional<TargetCampaignStat> findByOwnerIdAndCampaignIdAndStatDate(UUID ownerId, UUID campaignId, LocalDate date);

    Optional<TargetCampaignStat> findByOwnerIdAndCampaignIdAndId(UUID ownerId, UUID campaignId, UUID id);
}
