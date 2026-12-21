package com.frilanceos.backend.targets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.auth.Role;
import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.clients.Client;
import com.frilanceos.backend.clients.ClientAssigneeRepository;
import com.frilanceos.backend.clients.ClientRepository;
import com.frilanceos.backend.clients.ClientStage;
import com.frilanceos.backend.clients.ClientStatus;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.targets.dto.CreateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetBoardDto;
import com.frilanceos.backend.targets.dto.TargetResponse.TargetTaskDto;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskRequest;
import com.frilanceos.backend.targets.dto.UpdateTargetTaskStatusRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

/** The board's rules as plain service logic over mockable repositories — no Docker needed. */
@ExtendWith(MockitoExtension.class)
class TargetServiceTest {

    @Mock
    private TargetTaskRepository taskRepository;
    @Mock
    private ClientRepository clientRepository;
    @Mock
    private ClientAssigneeRepository clientAssigneeRepository;
    @Mock
    private AccessService accessService;
    @Mock
    private UserAccountRepository userAccountRepository;

    private TargetService targetService;

    private final UUID tenantId = UUID.randomUUID();
    private final SecurityUser owner = new SecurityUser(UUID.randomUUID(), tenantId, Role.OWNER);

    @BeforeEach
    void setUp() {
        targetService = new TargetService(taskRepository,
                new ClientVisibility(clientRepository, clientAssigneeRepository), accessService,
                userAccountRepository);
        TenantContext.set(tenantId, tenantId);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void stubSave() {
        when(taskRepository.save(any(TargetTask.class))).thenAnswer(invocation -> {
            TargetTask task = invocation.getArgument(0);
            ReflectionTestUtils.setField(task, "id", UUID.randomUUID());
            return task;
        });
    }

    private Client visibleClient(ClientStatus status) {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", status,
                null, null, null, null, null, null, null, ClientStage.INTRO);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        when(clientRepository.findById(any())).thenReturn(Optional.of(client));
        return client;
    }

    private Client plainClient() {
        Client client = new Client(tenantId, "MUSE'23", "Beauty", ClientStatus.ACTIVE,
                null, null, null, null, null, null, null, ClientStage.INTRO);
        ReflectionTestUtils.setField(client, "id", UUID.randomUUID());
        return client;
    }

    /** A task that is not looked up by id — for tests that only read its state. */
    private TargetTask newTask(Client client, TargetTaskStatus status, LocalDate due) {
        TargetTask task = new TargetTask(tenantId, client.getId(), client.getName(), TargetTaskKind.LAUNCH,
                "Запуск", null, due, status, owner.getUserId(), "Власниця");
        ReflectionTestUtils.setField(task, "id", UUID.randomUUID());
        return task;
    }

    private TargetTask taskOn(Client client, TargetTaskStatus status, LocalDate due) {
        TargetTask task = newTask(client, status, due);
        when(taskRepository.findById(task.getId())).thenReturn(Optional.of(task));
        return task;
    }

    @Test
    void createsATodoTaskByDefaultAndTrimsText() {
        stubSave();
        Client client = visibleClient(ClientStatus.ACTIVE);

        TargetTaskDto created = targetService.createTask(owner, new CreateTargetTaskRequest(
                client.getId(), TargetTaskKind.CREATIVE, "  Нові креативи  ", "   ", null, null));

        ArgumentCaptor<TargetTask> saved = ArgumentCaptor.forClass(TargetTask.class);
        verify(taskRepository).save(saved.capture());
        verify(accessService).requireEdit(owner, AppSection.TARGET);
        assertThat(saved.getValue().getStatus()).isEqualTo(TargetTaskStatus.TODO);
        assertThat(saved.getValue().getTitle()).isEqualTo("Нові креативи");
        assertThat(saved.getValue().getDescription()).isNull();
        assertThat(saved.getValue().getOwnerId()).isEqualTo(tenantId);
        assertThat(created.status()).isEqualTo("TODO");
    }

    @Test
    void refusesToCreateATaskForACompletedClient() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);

        assertThatThrownBy(() -> targetService.createTask(owner, new CreateTargetTaskRequest(
                completed.getId(), TargetTaskKind.LAUNCH, "Запуск", null, null, null)))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> {
                    ApiException api = (ApiException) thrown;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getCode()).isEqualTo(TargetService.COMPLETED_CLIENT_CODE);
                });
        verify(taskRepository, never()).save(any());
    }

    @Test
    void leavesEveryOtherWriteOnACompletedClientsTasksAlone() {
        Client completed = visibleClient(ClientStatus.ARCHIVED);
        TargetTask task = taskOn(completed, TargetTaskStatus.TODO, null);

        targetService.updateTask(owner, task.getId(), new UpdateTargetTaskRequest(completed.getId(),
                TargetTaskKind.REPORT, "Звіт", "Фінальний", null, TargetTaskStatus.IN_PROGRESS));
        assertThat(task.getTitle()).isEqualTo("Звіт");

        targetService.updateStatus(owner, task.getId(), new UpdateTargetTaskStatusRequest(TargetTaskStatus.DONE));
        assertThat(task.getStatus()).isEqualTo(TargetTaskStatus.DONE);

        targetService.deleteTask(owner, task.getId());
        verify(taskRepository).delete(task);
    }

    @Test
    void aTaskOfAnotherTenantIsNotFound() {
        Client client = plainClient();
        TargetTask foreign = new TargetTask(UUID.randomUUID(), client.getId(), client.getName(),
                TargetTaskKind.LAUNCH, "Чужа", null, null, TargetTaskStatus.TODO, null, null);
        ReflectionTestUtils.setField(foreign, "id", UUID.randomUUID());
        when(taskRepository.findById(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> targetService.updateStatus(owner, foreign.getId(),
                new UpdateTargetTaskStatusRequest(TargetTaskStatus.DONE)))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> assertThat(((ApiException) thrown).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(foreign.getStatus()).isEqualTo(TargetTaskStatus.TODO);
    }

    @Test
    void overdueMeansOpenAndPastDueOnly() {
        LocalDate today = LocalDate.now();
        Client client = plainClient();

        assertThat(newTask(client, TargetTaskStatus.TODO, today.minusDays(1)).isOverdue(today)).isTrue();
        assertThat(newTask(client, TargetTaskStatus.TODO, today).isOverdue(today)).isFalse();
        assertThat(newTask(client, TargetTaskStatus.DONE, today.minusDays(5)).isOverdue(today)).isFalse();
        assertThat(newTask(client, TargetTaskStatus.IN_PROGRESS, null).isOverdue(today)).isFalse();
    }

    @Test
    void boardListsOpenTasksByDueDateThenDoneAndCountsThem() {
        LocalDate today = LocalDate.now();
        Client client = plainClient();
        when(clientRepository.findByOwnerId(tenantId)).thenReturn(List.of(client));

        TargetTask done = newTask(client, TargetTaskStatus.DONE, today.minusDays(9));
        TargetTask later = newTask(client, TargetTaskStatus.TODO, today.plusDays(3));
        TargetTask overdue = newTask(client, TargetTaskStatus.IN_PROGRESS, today.minusDays(2));
        TargetTask undated = newTask(client, TargetTaskStatus.TODO, null);
        when(taskRepository.findByOwnerIdAndClientIdIn(any(), any()))
                .thenReturn(List.of(done, later, undated, overdue));

        TargetBoardDto board = targetService.getBoard(owner, null);

        verify(accessService).requireView(owner, AppSection.TARGET);
        assertThat(board.tasks()).extracting(TargetTaskDto::id).containsExactly(
                overdue.getId().toString(), later.getId().toString(), undated.getId().toString(),
                done.getId().toString());
        assertThat(board.totalTasks()).isEqualTo(4);
        assertThat(board.doneTasks()).isEqualTo(1);
        assertThat(board.overdueTasks()).isEqualTo(1);
    }
}
