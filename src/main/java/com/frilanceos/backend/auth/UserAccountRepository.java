package com.frilanceos.backend.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Deliberately not a repository over a {@code TenantScopedEntity}: user
 * accounts are looked up by email (login) or id (JWT resolution), never by
 * tenant, so the usual "filter by ownerId" rule does not apply here. The one
 * exception is {@link #findByAgencyOwnerId}, used by the Team module to list
 * an agency's PM/SMM/Targetolog members — {@code agencyOwnerId} there *is*
 * the tenant-scoping key (see {@link UserAccount#tenantId()}), so filtering
 * by it is the isolation boundary, not a violation of it.
 */
public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    Optional<UserAccount> findByTelegramLinkCode(String telegramLinkCode);

    List<UserAccount> findByTelegramChatId(Long telegramChatId);

    /** Everyone who connected the bot, across all tenants: for the 9:00 notices. */
    List<UserAccount> findByTelegramChatIdIsNotNull();

    Optional<UserAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);

    Optional<UserAccount> findFirstByEmailIgnoreCase(String email);

    List<UserAccount> findByAgencyOwnerId(UUID agencyOwnerId);

    /**
     * Tenant-scoped single lookup, for the Team module's mutations: an owner
     * passing a member id from another agency must get "not found", not that
     * agency's account. Same isolation boundary as
     * {@link #findByAgencyOwnerId}, narrowed to one row.
     */
    Optional<UserAccount> findByIdAndAgencyOwnerId(UUID id, UUID agencyOwnerId);


    /** True when this account was deleted — used to close an agency's client cabinets with it. */
    boolean existsByIdAndStatus(UUID id, UserStatus status);

    /** Deleted accounts whose 30 days are up and that still hold something to purge. */
    List<UserAccount> findByStatusAndDeletedAtBeforeAndDeletedEmailIsNotNull(UserStatus status, Instant before);
}
