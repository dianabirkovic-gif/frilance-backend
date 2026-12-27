package com.frilanceos.backend.contentplan.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/** A post dragged to another day in the plan (Diana, Dec 27): only its date changes. */
public record MovePostRequest(
        @NotNull LocalDate scheduledDate
) {
}
