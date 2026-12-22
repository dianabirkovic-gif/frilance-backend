package com.frilanceos.backend.contentplan;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostClientDecisionRepository extends JpaRepository<PostClientDecision, UUID> {

    List<PostClientDecision> findByOwnerIdAndPostIdOrderByDecidedAtAsc(UUID ownerId, UUID postId);

    List<PostClientDecision> findByOwnerIdAndPostIdInOrderByDecidedAtAsc(UUID ownerId, Collection<UUID> postIds);
}
