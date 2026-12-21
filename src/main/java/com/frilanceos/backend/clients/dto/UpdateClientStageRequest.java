package com.frilanceos.backend.clients.dto;

import com.frilanceos.backend.clients.ClientStage;
import jakarta.validation.constraints.NotNull;

public record UpdateClientStageRequest(@NotNull ClientStage stage) {
}
