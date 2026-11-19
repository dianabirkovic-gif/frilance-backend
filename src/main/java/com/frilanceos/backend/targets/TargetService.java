package com.frilanceos.backend.targets;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CreateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetBoardDto;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetClientDto;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetTaskDto;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskStatusRequest;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Target section's task board. Same two checks as the content plan, which
 * answer different questions: {@link AccessService} — may this member open /
 * write in the Target section at all (the owner's per-member grant); and
 * {@link ClientVisibility} — whose tasks are these (an assigned-clients-only
 * member never sees another client's). Every query is scoped to
 * {@code TenantContext.currentTenantId()}.
 *
 * <p>A task of a completed client may still be edited and closed, but a new one
 * may not be created — the record of what ran must not be frozen half-finished.
 */
@Service
public class TargetService {

    /** Tagged for the UI, which says this in Ukrainian rather than echoing the message. */
    static final String COMPLETED_CLIENT_CODE = "CLIENT_COMPLETED";

    private final TargetTaskRepository taskRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final UserAccountRepository userAccountRepository;

    public TargetService(TargetTaskRepository taskRepository, ClientVisibility clientVisibility,
                         AccessService accessService, UserAccountRepository userAccountRepository) {
        this.taskRepository = taskRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.userAccountRepository = userAccountRepository;
    }

    @Transactional(readOnly = true)
    public TargetBoardDto getBoard(SecurityUser currentUser, UUID clientId) {
        accessService.requireView(currentUser, AppSection.TARGET);
        LocalDate today = LocalDate.now();

        List<Client> clients = clientVisibility.visibleClients(currentUser).stream()
                .sorted(Comparator.comparing(Client::getName))
                .toList();

        // An id outside the member's clients 404s instead of an empty board that reads as "no tasks".
        Set<UUID> queriedClientIds = clientId != null
                ? Set.of(clientVisibility.findVisibleOrThrow(currentUser, clientId).getId())
                : clients.stream().map(Client::getId).collect(Collectors.toSet());

        List<TargetTask> tasks = queriedClientIds.isEmpty()
                ? List.of()
                : taskRepository.findByOwnerIdAndClientIdIn(TenantContext.currentTenantId(), queriedClientIds)
                        .stream()
                        .sorted(boardOrder())
                        .toList();

        return new TargetBoardDto(
                clientId != null ? clientId.toString() : null,
                clients.stream()
                        .map(client -> new TargetClientDto(client.getId().toString(), client.getName(),
                                isCompleted(client)))
                        .toList(),
                tasks.size(),
                (int) tasks.stream().filter(task -> task.getStatus() == TargetTaskStatus.DONE).count(),
                (int) tasks.stream().filter(task -> task.isOverdue(today)).count(),
                tasks.stream().map(task -> toDto(task, today)).toList());
    }

    @Transactional
    public TargetTaskDto createTask(SecurityUser currentUser, CreateTargetTaskRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        Client client = clientVisibility.findVisibleOrThrow(currentUser, request.clientId());
        if (isCompleted(client)) {
            throw ApiException.badRequest("Cannot add a task for a completed client")
                    .withCode(COMPLETED_CLIENT_CODE);
        }

        TargetTask task = new TargetTask(
                TenantContext.currentTenantId(),
                client.getId(),
                client.getName(),
                request.kind(),
                request.title().trim(),
                trimToNull(request.description()),
                request.dueDate(),
                request.status() != null ? request.status() : TargetTaskStatus.TODO,
                currentUser.getUserId(),
                authorNameOf(currentUser));
        taskRepository.save(task);
        return toDto(task, LocalDate.now());
    }

    @Transactional
    public TargetTaskDto updateTask(SecurityUser currentUser, UUID taskId, UpdateTargetTaskRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetTask task = findVisibleOrThrow(currentUser, taskId);
        // Re-resolved rather than trusted: moving a task to a client the member cannot see
        // would hand it to someone else's board and take it out of their reach in one write.
        Client client = clientVisibility.findVisibleOrThrow(currentUser, request.clientId());

        task.update(client.getId(), client.getName(), request.kind(), request.title().trim(),
                trimToNull(request.description()), request.dueDate(), request.status());
        return toDto(task, LocalDate.now());
    }

    @Transactional
    public TargetTaskDto updateStatus(SecurityUser currentUser, UUID taskId, UpdateTargetTaskStatusRequest request) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        TargetTask task = findVisibleOrThrow(currentUser, taskId);
        task.updateStatus(request.status());
        return toDto(task, LocalDate.now());
    }

    @Transactional
    public void deleteTask(SecurityUser currentUser, UUID taskId) {
        accessService.requireEdit(currentUser, AppSection.TARGET);
        taskRepository.delete(findVisibleOrThrow(currentUser, taskId));
    }

    /** Reachable when it belongs to this tenant <em>and</em> to a client the member may see; 404 for both. */
    private TargetTask findVisibleOrThrow(SecurityUser currentUser, UUID taskId) {
        TargetTask task = taskRepository.findById(taskId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Task not found"));
        try {
            clientVisibility.findVisibleOrThrow(currentUser, task.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Task not found");
        }
        return task;
    }

    /** Open tasks first (by due date, undated last), then done ones; title breaks ties. */
    private static Comparator<TargetTask> boardOrder() {
        return Comparator
                .comparing((TargetTask task) -> task.getStatus() == TargetTaskStatus.DONE)
                .thenComparing(TargetTask::getDueDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(TargetTask::getTitle);
    }

    private String authorNameOf(SecurityUser currentUser) {
        return userAccountRepository.findById(currentUser.getUserId())
                .map(UserAccount::getFullName)
                .orElse(null);
    }

    private static boolean isCompleted(Client client) {
        return client.getStatus() == ClientStatus.ARCHIVED;
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static TargetTaskDto toDto(TargetTask task, LocalDate today) {
        return new TargetTaskDto(
                task.getId().toString(),
                task.getClientId().toString(),
                task.getClientName(),
                task.getKind().name(),
                task.getTitle(),
                task.getDescription(),
                task.getDueDate(),
                task.getStatus().name(),
                task.isOverdue(today),
                task.getAuthorId() != null ? task.getAuthorId().toString() : null,
                task.getAuthorName(),
                task.getCreatedAt());
    }
}
