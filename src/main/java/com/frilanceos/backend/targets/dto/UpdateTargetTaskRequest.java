package com.frilanceos.backend.targets.dto;

import com.frilanceos.backend.targets.TargetTaskKind;
import com.frilanceos.backend.targets.TargetTaskStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/** A full replacement of the editable fields, so every one is sent (a null dueDate clears it). */
public record UpdateTargetTaskRequest(
        @NotNull UUID clientId,
        @NotNull TargetTaskKind kind,
        @NotBlank @Size(max = 255) String title,
        @Size(max = 2000) String description,
        LocalDate dueDate,
        @NotNull TargetTaskStatus status
) {
}
