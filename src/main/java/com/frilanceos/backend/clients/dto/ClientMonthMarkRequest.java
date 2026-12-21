package com.frilanceos.backend.clients.dto;

import jakarta.validation.constraints.NotBlank;

public record ClientMonthMarkRequest(@NotBlank String key, boolean done) {
}
