package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.RoleAccessPolicy;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Перевірка в агенції»: in an agency, content is checked by the owner or a project manager before
 * it goes to the client's cabinet. The owner picks who checks which format in Налаштування; a
 * format nobody was picked for is checked by the owner and every project manager. The owner can
 * always check. A freelancer has no agency and no such step: the client alone approves.
 */
@Service
public class AgencyCheckService {

    public record Person(String id, String name, String role) {
    }

    /** {@code available}: this account is an agency. {@code checkers}: format → user ids; a missing format is the default. */
    public record CheckSettings(boolean available, boolean enabled, Map<String, List<String>> checkers,
                                List<Person> people) {
    }

    public record UpdateCheckSettings(boolean enabled, Map<PostType, List<UUID>> checkers) {
    }

    private final ContentCheckerRepository checkerRepository;
    private final UserAccountRepository userAccountRepository;

    public AgencyCheckService(ContentCheckerRepository checkerRepository, UserAccountRepository userAccountRepository) {
        this.checkerRepository = checkerRepository;
        this.userAccountRepository = userAccountRepository;
    }

    /** Is the check step on for this tenant? Always off for a freelancer. */
    @Transactional(readOnly = true)
    public boolean isOn(UUID tenantId) {
        return userAccountRepository.findById(tenantId)
                .filter(AgencyCheckService::isAgencyOwner)
                .map(UserAccount::isContentCheck)
                .orElse(false);
    }

    /** An agency is a tenant whose owner registered as an agency; a freelancer is not one. */
    private static boolean isAgencyOwner(UserAccount owner) {
        return owner.getRole() == Role.OWNER;
    }

    @Transactional(readOnly = true)
    public boolean canCheck(SecurityUser user, PostType type) {
        return canCheck(user.getTenantId(), user.getUserId(), user.getRole(), type,
                checkerRepository.findByOwnerIdAndPostType(user.getTenantId(), type));
    }

    /** The formats this person may check; empty when the step is off. */
    @Transactional(readOnly = true)
    public Set<PostType> checkableTypes(SecurityUser user) {
        if (!isOn(user.getTenantId())) {
            return EnumSet.noneOf(PostType.class);
        }
        List<ContentChecker> all = checkerRepository.findByOwnerId(user.getTenantId());
        Set<PostType> result = EnumSet.noneOf(PostType.class);
        for (PostType type : PostType.values()) {
            List<ContentChecker> forType = all.stream().filter(row -> row.getPostType() == type).toList();
            if (canCheck(user.getTenantId(), user.getUserId(), user.getRole(), type, forType)) {
                result.add(type);
            }
        }
        return result;
    }

    private static boolean canCheck(UUID tenantId, UUID userId, Role role, PostType type, List<ContentChecker> picked) {
        if (userId.equals(tenantId) && RoleAccessPolicy.forRole(role).ownsTenant()) {
            return true;
        }
        if (!picked.isEmpty()) {
            return picked.stream().anyMatch(row -> row.getUserId().equals(userId));
        }
        return role == Role.PROJECT_MANAGER;
    }

    /** Who to tell that content of this format waits for a check: the picked people and the owner. */
    @Transactional(readOnly = true)
    public List<UserAccount> checkersFor(UUID tenantId, PostType type) {
        List<ContentChecker> picked = checkerRepository.findByOwnerIdAndPostType(tenantId, type);
        return Stream.concat(userAccountRepository.findById(tenantId).stream(),
                        userAccountRepository.findByAgencyOwnerId(tenantId).stream())
                .filter(account -> account.getStatus() == UserStatus.ACTIVE)
                .filter(account -> canCheck(tenantId, account.getId(), account.getRole(), type, picked))
                .toList();
    }

    @Transactional(readOnly = true)
    public CheckSettings settings(SecurityUser currentUser) {
        requireOwner(currentUser);
        UUID tenantId = currentUser.getTenantId();
        UserAccount owner = userAccountRepository.findById(tenantId).orElse(null);
        if (owner == null || !isAgencyOwner(owner)) {
            return new CheckSettings(false, false, Map.of(), List.of());
        }
        Map<String, List<String>> checkers = new LinkedHashMap<>();
        for (ContentChecker row : checkerRepository.findByOwnerId(tenantId)) {
            checkers.computeIfAbsent(row.getPostType().name(), key -> new ArrayList<>()).add(row.getUserId().toString());
        }
        return new CheckSettings(true, owner.isContentCheck(), checkers, people(tenantId));
    }

    @Transactional
    public CheckSettings update(SecurityUser currentUser, UpdateCheckSettings request) {
        requireOwner(currentUser);
        UUID tenantId = currentUser.getTenantId();
        UserAccount owner = userAccountRepository.findById(tenantId)
                .filter(AgencyCheckService::isAgencyOwner)
                .orElseThrow(() -> ApiException.badRequest("Only an agency checks content before the client")
                        .withCode("NOT_AN_AGENCY"));
        Set<UUID> team = people(tenantId).stream().map(person -> UUID.fromString(person.id()))
                .collect(Collectors.toSet());
        owner.setContentCheck(request.enabled());
        checkerRepository.deleteByOwnerId(tenantId);
        checkerRepository.flush();
        if (request.checkers() != null) {
            request.checkers().forEach((type, ids) -> {
                if (type == null || ids == null) {
                    return;
                }
                for (UUID id : new LinkedHashSet<>(ids)) {
                    if (!team.contains(id)) {
                        throw ApiException.badRequest("Not on this team").withCode("NOT_ON_TEAM");
                    }
                    checkerRepository.save(new ContentChecker(tenantId, type, id));
                }
            });
        }
        return settings(currentUser);
    }

    /** The owner and the active team members, for the «who checks» picker. */
    private List<Person> people(UUID tenantId) {
        return Stream.concat(userAccountRepository.findById(tenantId).stream(),
                        userAccountRepository.findByAgencyOwnerId(tenantId).stream()
                                .filter(account -> account.getStatus() == UserStatus.ACTIVE))
                .map(account -> new Person(account.getId().toString(), account.getFullName(), account.getRole().name()))
                .toList();
    }

    private static void requireOwner(SecurityUser currentUser) {
        if (!RoleAccessPolicy.forRole(currentUser.getRole()).ownsTenant()) {
            throw ApiException.forbidden("Only the owner sets who checks content");
        }
    }
}
