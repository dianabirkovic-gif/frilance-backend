package com.frilanceos.backend.account;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.storage.FileStorage;
import com.frilanceos.backend.team.TeamMemberRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * «Видалити акаунт» — Apple's guideline 5.1.1(v) for the iPhone app, and §9 of the terms on the
 * site: the account closes at once and its data is deleted 30 days later, so a mistake can
 * still be undone by support in between.
 *
 * <p>Who deletes decides what goes:
 * <ul>
 *   <li>An agency owner or a freelancer <em>is</em> the workspace. Deleting closes it for
 *       everyone in it (the team can no longer sign in, the clients' cabinets stop opening) and
 *       the purge removes every row of the tenant, every stored file and every account in it.</li>
 *   <li>A team member deletes only themselves. The agency's work stays with the agency; they
 *       leave the roster and their clients at once, and the purge strips their row of everything
 *       that says who they were (the row itself stays, since the agency's posts point at it).</li>
 * </ul>
 */
@Service
public class AccountDeletionService {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    private final UserAccountRepository userAccountRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final ClientAssigneeRepository clientAssigneeRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final FileStorage fileStorage;
    private final TransactionTemplate transaction;
    private final long retentionDays;
    private final Clock clock;

    public AccountDeletionService(UserAccountRepository userAccountRepository,
                                  TeamMemberRepository teamMemberRepository,
                                  ClientAssigneeRepository clientAssigneeRepository,
                                  PasswordEncoder passwordEncoder, JdbcTemplate jdbc, FileStorage fileStorage,
                                  PlatformTransactionManager transactionManager,
                                  @Value("${app.account.retention-days:30}") long retentionDays) {
        this.userAccountRepository = userAccountRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.clientAssigneeRepository = clientAssigneeRepository;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.fileStorage = fileStorage;
        this.transaction = new TransactionTemplate(transactionManager);
        this.retentionDays = retentionDays;
        this.clock = Clock.systemUTC();
    }

    @Transactional
    public void delete(SecurityUser currentUser, DeleteAccountRequest request) {
        UserAccount account = userAccountRepository.findById(currentUser.getUserId())
                .filter(found -> found.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> ApiException.unauthorized("Access closed"));
        if (!passwordEncoder.matches(request.password(), account.getPasswordHash())) {
            throw ApiException.badRequest("Wrong password").withCode("WRONG_PASSWORD");
        }

        Instant now = Instant.now(clock);
        if (account.getAgencyOwnerId() == null) {
            UUID tenantId = account.getId();
            for (UserAccount member : userAccountRepository.findByAgencyOwnerId(tenantId)) {
                if (member.getStatus() != UserStatus.DELETED) {
                    member.markDeleted(now);
                }
            }
            // Clients stop getting Telegram notices from a workspace that is gone.
            jdbc.update("UPDATE client_portal_link SET tg_chat_id = NULL, tg_link_code = NULL WHERE owner_id = ?", tenantId);
        } else {
            UUID tenantId = account.getAgencyOwnerId();
            clientAssigneeRepository.deleteAll(clientAssigneeRepository.findByOwnerIdAndUserId(tenantId, account.getId()));
            teamMemberRepository.findByUserIdAndOwnerId(account.getId(), tenantId).ifPresent(teamMemberRepository::delete);
        }
        account.markDeleted(now);
    }

    /**
     * The daily purge of accounts deleted more than {@code retentionDays} ago. Each runs in its
     * own transaction: one that fails is logged and retried the next day without holding up the rest.
     *
     * @return how many accounts were purged
     */
    public int purgeExpired() {
        return purgeOlderThan(Instant.now(clock).minus(Duration.ofDays(retentionDays)));
    }

    int purgeOlderThan(Instant cutoff) {
        List<UserAccount> due = new ArrayList<>(userAccountRepository
                .findByStatusAndDeletedAtBeforeAndDeletedEmailIsNotNull(UserStatus.DELETED, cutoff));
        // Workspaces first: purging one takes its members with it.
        due.sort(Comparator.comparing(account -> account.getAgencyOwnerId() != null));
        int purged = 0;
        for (UserAccount account : due) {
            UUID id = account.getId();
            try {
                Boolean done = transaction.execute(status -> purgeOne(id));
                if (Boolean.TRUE.equals(done)) {
                    purged++;
                }
            } catch (RuntimeException e) {
                log.error("Could not purge deleted account {}; will retry", id, e);
            }
        }
        return purged;
    }

    private boolean purgeOne(UUID accountId) {
        UserAccount account = userAccountRepository.findById(accountId).orElse(null);
        if (account == null || account.getStatus() != UserStatus.DELETED || account.getDeletedEmail() == null) {
            return false;
        }
        if (account.getAgencyOwnerId() == null) {
            purgeWorkspace(accountId);
        } else {
            account.anonymize();
        }
        return true;
    }

    /**
     * Every table that holds a workspace's data carries {@code owner_id} (see this repo's
     * CLAUDE.md, «Tenant isolation»), so the list is read from the schema itself and a table
     * added later can't be forgotten here. Files on disk go once the rows are gone for good.
     */
    private void purgeWorkspace(UUID tenantId) {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND column_name = 'owner_id'
                ORDER BY table_name""", String.class);
        List<String> fileTables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND column_name = 'storage_key'""", String.class);

        List<String> storedKeys = new ArrayList<>();
        for (String table : fileTables) {
            if (tables.contains(table)) {
                storedKeys.addAll(jdbc.queryForList("SELECT storage_key FROM " + quoted(table)
                        + " WHERE owner_id = ? AND storage_key IS NOT NULL", String.class, tenantId));
            }
        }
        for (String table : tables) {
            jdbc.update("DELETE FROM " + quoted(table) + " WHERE owner_id = ?", tenantId);
        }
        jdbc.update("DELETE FROM user_account WHERE agency_owner_id = ?", tenantId);
        jdbc.update("DELETE FROM user_account WHERE id = ?", tenantId);
        storedKeys.forEach(this::deleteFileAfterCommit);
    }

    private static String quoted(String table) {
        if (!table.matches("[a-z_][a-z0-9_]*")) {
            throw new IllegalStateException("Unexpected table name: " + table);
        }
        return "\"" + table + "\"";
    }

    private void deleteFileAfterCommit(String key) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    fileStorage.delete(key);
                } catch (RuntimeException e) {
                    log.warn("Could not delete stored file {} of a purged account", key, e);
                }
            }
        });
    }
}
