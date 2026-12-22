package com.frilanceos.backend.contentplan;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostRepository extends JpaRepository<Post, UUID> {

    List<Post> findByOwnerIdAndScheduledDateBetweenOrderByScheduledDateAsc(
            UUID ownerId, LocalDate from, LocalDate to);

    /**
     * The content-plan screen's month, and the dashboard's week. {@code clientIds}
     * is the set of clients this member may see (FR-08: "SMM бачить у
     * контент-плані лише публікації прикріплених до нього клієнтів") — never
     * every client of the tenant unless the caller established that first.
     */
    List<Post> findByOwnerIdAndClientIdInAndScheduledDateBetweenOrderByScheduledDateAscTitleAsc(
            UUID ownerId, Collection<UUID> clientIds, LocalDate from, LocalDate to);

    /** The client card's "next scheduled post" — nearest upcoming post for one client. */
    Optional<Post> findFirstByOwnerIdAndClientIdAndScheduledDateGreaterThanEqualOrderByScheduledDateAsc(
            UUID ownerId, UUID clientId, LocalDate from);

    /**
     * A client's posts, for when the client is deleted. {@code post.client_id} has no
     * foreign key (it predates the content plan), so the database does not cascade
     * this — without it the posts would outlive their client as orphans.
     */
    void deleteByOwnerIdAndClientId(UUID ownerId, UUID clientId);

    /** Content waiting in «Перевірка в агенції» for these clients, any date. */
    List<Post> findByOwnerIdAndClientIdInAndStatusOrderByScheduledDateAscTitleAsc(UUID ownerId,
                                                                               java.util.Collection<UUID> clientIds,
                                                                               PostStatus status);

    long countByOwnerId(UUID ownerId);
}
