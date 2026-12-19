package com.frilanceos.backend.portal;

import com.frilanceos.backend.clientwork.ClientWorkDtos.ClientRequestDto;
import com.frilanceos.backend.targets.CampaignMetrics;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** What the client cabinet sends and receives. */
public final class PortalDtos {

    private PortalDtos() {
    }

    /** The agency's view of a client's link: whether there is one, and its token to build the address. */
    public record PortalLinkDto(boolean active, String token, Instant createdAt) {
    }

    /**
     * One month of the cabinet. {@code contentEnabled}/{@code targetEnabled}
     * follow the agency's section switches, so a freelancer who does only SMM
     * shows no empty «Реклама» tab.
     */
    public record PortalDto(
            String clientName,
            String agencyName,
            String month,
            boolean contentEnabled,
            boolean targetEnabled,
            List<PortalPostDto> posts,
            List<PortalCampaignDto> campaigns,
            /** The «Оплата» tab: on unless the agency switched its finance section off. */
            boolean financeEnabled,
            List<PortalInvoiceDto> invoices,
            /** How to pay, as the agency wrote it in its settings; null when not filled in. */
            String paymentDetails,
            /** «Домовленості» as the agency wrote them; null when nothing is written. */
            String agreements,
            /** The client's own «Новий запит» list, newest first, with where each one stands. */
            List<ClientRequestDto> requests
    ) {
    }

    /**
     * One invoice as the client sees it: what, how much, by when, and whether
     * it is paid. Never the team's description or how the agency books it.
     * {@code status} is PENDING, OVERDUE or PAID.
     */
    public record PortalInvoiceDto(
            String id,
            String title,
            String invoiceNumber,
            BigDecimal amount,
            String currency,
            LocalDate issueDate,
            LocalDate dueDate,
            String status
    ) {
    }

    /** A post as the client sees it: no team note, no author, no rating. */
    public record PortalPostDto(
            String id,
            LocalDate date,
            String type,
            String title,
            String status,
            List<String> platforms,
            String caption,
            String clientDecision,
            String clientComment,
            /** Pictures and videos, in carousel order; bytes at {@code /api/v1/portal/{token}/media/{id}}. */
            List<PortalMediaDto> media
    ) {
    }

    public record PortalMediaDto(String id, String kind, String name) {
    }

    /** One campaign with its numbers for the month — the client's own ad money and results, nothing of the agency's. */
    public record PortalCampaignDto(
            String name,
            String platform,
            String status,
            LocalDate startDate,
            LocalDate endDate,
            CampaignMetrics metrics
    ) {
    }

    public enum Decision {
        APPROVE,
        REQUEST_CHANGES
    }

    public record DecisionRequest(@NotNull Decision decision, @Size(max = 2000) String comment) {
    }
}
