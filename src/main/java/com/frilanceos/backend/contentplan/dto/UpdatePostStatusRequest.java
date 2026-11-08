package com.frilanceos.backend.contentplan.dto;

import com.frilanceos.backend.contentplan.PostStatus;
import jakarta.validation.constraints.NotNull;

/** The status chip's click-to-advance, kept separate from a full edit. */
public record UpdatePostStatusRequest(
        @NotNull PostStatus status
) {
}
