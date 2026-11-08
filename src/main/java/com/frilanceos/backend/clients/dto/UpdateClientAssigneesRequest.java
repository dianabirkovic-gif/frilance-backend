package com.frilanceos.backend.clients.dto;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * Restaffing a client, on its own.
 *
 * <p>A separate endpoint rather than the full {@code PUT /clients/{id}} on
 * purpose: {@code ClientDetailDto} — everything a client screen actually
 * holds — carries no {@code tariffPlan} and only a formatted
 * {@code cooperationDurationLabel} rather than the start date, so a caller
 * rebuilding a whole update request from what it can see would silently null
 * both. Narrow updates cannot lose a field they never mention.
 *
 * <p>The list is the whole staffing: a member missing from it is removed, and
 * an empty list unstaffs everyone. Not null, though — an absent list is
 * almost always a caller bug rather than "remove everybody".
 */
public record UpdateClientAssigneesRequest(@NotNull List<UUID> assigneeIds) {
}
