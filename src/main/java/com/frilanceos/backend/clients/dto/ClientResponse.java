package com.frilanceos.backend.clients.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DTOs behind the Clients screen (clients.html) — one aggregated shape per endpoint. */
public final class ClientResponse {

    private ClientResponse() {
    }

    /** One member staffed on a client, and the team roster the picker offers. */
    public record AssigneeDto(
            String id,
            String name,
            String initials,
            String role
    ) {
    }

    public record ClientListItemDto(
            String id,
            String name,
            String niche,
            List<AssigneeDto> assignees,
            String status,
            String nextPostLabel,
            /** See {@code revenueScope}: the agency's fee for the owner, one's own pay for a member. */
            BigDecimal monthlyRevenue,
            /** {@code AGENCY} (the owner's whole picture) or {@code PERSONAL} (this member's pay from the client). */
            RevenueScope revenueScope,
            String lastActivityLabel,
            /** For a client in «Архів»: the day its posts and files are deleted; null otherwise. */
            LocalDate dataDeletesOn,
            /** True once that day has passed and they are gone. */
            boolean dataCleared
    ) {
    }

    public record ClientDetailDto(
            String id,
            String name,
            String niche,
            List<AssigneeDto> assignees,
            String status,
            BigDecimal monthlyRevenue,
            RevenueScope revenueScope,
            String cooperationDurationLabel,
            String contactName,
            String contactRole,
            String contactPhone,
            String contactEmail,
            String stage,
            List<ActivityEntryDto> activity,
            /**
             * What the owner needs to edit the card — the terms of the deal. Null for
             * anyone else: a member neither sees nor can PUT them, so there is
             * nothing for them to read here.
             */
            String tariffPlan,
            LocalDate cooperationStartDate,
            BigDecimal serviceCost,
            LocalDate dataDeletesOn,
            boolean dataCleared
    ) {
    }

    public record ActivityEntryDto(
            String timeLabel,
            String actorInitials,
            String actorName,
            String description
    ) {
    }
}
