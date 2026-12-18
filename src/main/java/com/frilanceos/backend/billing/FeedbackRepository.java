package com.frilanceos.backend.billing;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FeedbackRepository extends JpaRepository<Feedback, UUID> {

    long countByUserIdAndCreatedAtAfter(UUID userId, Instant after);

    long countByOwnerId(UUID ownerId);
}
