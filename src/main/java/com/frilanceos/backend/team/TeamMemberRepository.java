package com.frilanceos.backend.team;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TeamMemberRepository extends JpaRepository<TeamMember, UUID> {

    List<TeamMember> findByOwnerIdOrderByLoadPercentDesc(UUID ownerId);

    Optional<TeamMember> findByUserId(UUID userId);

    /**
     * {@code userId}, not this row's own id: {@code TeamMemberResponse.id} —
     * what the frontend/API contract actually calls a member's id — is the
     * linked {@code UserAccount}'s id (see TeamService#toResponse), not this
     * join-row's own primary key. Look up by that.
     */
    Optional<TeamMember> findByUserIdAndOwnerId(UUID userId, UUID ownerId);
}