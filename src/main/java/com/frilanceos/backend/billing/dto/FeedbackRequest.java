package com.frilanceos.backend.billing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record FeedbackRequest(@NotBlank @Size(min = 20, max = 4000) String text) {
}
