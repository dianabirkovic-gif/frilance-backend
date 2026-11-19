package com.frilanceos.backend.targets.dto;

import com.frilanceos.backend.targets.TargetTaskStatus;
import jakarta.validation.constraints.NotNull;

/** The board's move between columns, kept separate from a full edit. */
public record UpdateTargetTaskStatusRequest(
        @NotNull TargetTaskStatus status
) {
}
