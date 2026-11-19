package com.frilanceos.backend.targets.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** DTOs behind the Таргет board — one aggregated shape per endpoint. */
public final class TargetResponse {

    private TargetResponse() {
    }

    /**
     * The board for the clients the caller may see, or for one of them.
     * {@code clients} is the section's own picker (same reasoning as the content
     * plan's): a member may hold Target access without Clients access.
     */
    public record TargetBoardDto(
            String selectedClientId,
            List<TargetClientDto> clients,
            int totalTasks,
            int doneTasks,
            int overdueTasks,
            List<TargetTaskDto> tasks
    ) {
    }

    /** {@code archived}: the cooperation is finished («Завершено») — create nothing new for it. */
    public record TargetClientDto(String id, String name, boolean archived) {
    }

    public record TargetTaskDto(
            String id,
            String clientId,
            String clientName,
            String kind,
            String title,
            String description,
            LocalDate dueDate,
            String status,
            boolean overdue,
            String authorId,
            String authorName,
            Instant createdAt
    ) {
    }
}
