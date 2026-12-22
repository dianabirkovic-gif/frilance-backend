package com.frilanceos.backend.contentplan;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContentCheckerRepository extends JpaRepository<ContentChecker, UUID> {

    List<ContentChecker> findByOwnerId(UUID ownerId);

    List<ContentChecker> findByOwnerIdAndPostType(UUID ownerId, PostType postType);

    void deleteByOwnerId(UUID ownerId);
}
