package com.frilanceos.backend.portal;

import com.frilanceos.backend.contentplan.PostType;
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

    /**
     * One person on the client's side with their own cabinet link, as the agency sees them: the
     * token to build the address, and what this person may do in the cabinet.
     */
    /** {@code approveTypes}: the formats this person approves; empty means every format. */
    public record PortalPersonDto(String id, String name, String role, String token, Instant createdAt,
                                  boolean canApprove, boolean seeAds, boolean seePayments, boolean canRequest,
                                  List<String> approveTypes) {
    }

    /** Add a person or change what they may do. The content plan is always visible. */
    public record PortalPersonRequest(@Size(max = 120) String name, @NotNull PortalRole role,
                                      boolean canApprove, boolean seeAds, boolean seePayments,
                                      boolean canRequest, List<PostType> approveTypes) {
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
            List<ClientRequestDto> requests,
            /** Who this link belongs to, for the greeting; name may be null. */
            String viewerName,
            String viewerRole,
            /** Whether this person may approve posts and send requests. */
            boolean canApprove,
            boolean canRequest,
            /** «Найближчі зустрічі»: the events the team chose to show, soonest first. */
            List<PortalMeetingDto> meetings
    ) {
    }

    /** A Zoom or a meeting with the client, as the cabinet shows it. {@code kind}: ZOOM, MEETING, SHOOT or OTHER. */
    public record PortalMeetingDto(String id, String title, String kind, java.time.Instant startsAt, String meetingUrl) {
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
            /** Who on the client's side answered, when the cabinet knows. */
            String clientDecidedBy,
            /** Pictures and videos, in carousel order; bytes at {@code /api/v1/portal/{token}/media/{id}}. */
            List<PortalMediaDto> media,
            /** Every answer from the cabinet on this post, oldest first: who approved, who asked for changes. */
            List<PortalDecisionDto> decisions,
            /** May the person on this link approve this post (their approval right and its format)? */
            boolean canApprove
    ) {
    }

    /** One answer: APPROVED or CHANGES_REQUESTED, the comment, who («Олена, власник»; null if unnamed), when. */
    public record PortalDecisionDto(String decision, String comment, String by, Instant at) {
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
