package com.frilanceos.backend.contentplan;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostAgencyCheckRepository extends JpaRepository<PostAgencyCheck, UUID> {

    List<PostAgencyCheck> findByOwnerIdAndPostIdOrderByCheckedAtAsc(UUID ownerId, UUID postId);
}
