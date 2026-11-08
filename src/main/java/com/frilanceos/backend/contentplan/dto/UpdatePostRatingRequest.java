package com.frilanceos.backend.contentplan.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * FR-08's 3-point effectiveness rating. {@code null} clears it (the mockup's
 * "скинути"), which is why the field isn't {@code @NotNull} — an absent
 * rating and a rating of zero are different answers.
 */
public record UpdatePostRatingRequest(
        @Min(1) @Max(3) Integer rating
) {
}
