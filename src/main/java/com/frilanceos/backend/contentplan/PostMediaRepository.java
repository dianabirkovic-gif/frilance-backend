package com.frilanceos.backend.contentplan;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostMediaRepository extends JpaRepository<PostMedia, UUID> {

    List<PostMedia> findByPostIdOrderByPositionAscCreatedAtAsc(UUID postId);

    List<PostMedia> findByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    long countByPostId(UUID postId);
}
