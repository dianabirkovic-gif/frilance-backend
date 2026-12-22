package com.frilanceos.backend.contentplan.dto;

import java.time.LocalDate;
import java.util.List;

/** DTOs behind the Контент-план screen (FR-08) — one aggregated shape per endpoint. */
public final class ContentPlanResponse {

    private ContentPlanResponse() {
    }

    /**
     * One client's month, or every visible client's month when no client is
     * selected.
     *
     * <p>{@code clients} is the section's own client picker, deliberately not
     * a call to {@code GET /api/v1/clients}: a member may hold Content access
     * without Clients access, and that endpoint would (correctly) 403 them out
     * of a picker they need to plan at all. Same rows, scoped by the same
     * {@code ClientVisibility}, served as part of the section that uses them.
     *
     * <p>{@code month} is {@code YYYY-MM}; the label above the calendar is
     * formatted client-side so it follows the user's chosen locale.
     */
    public record ContentPlanDto(
            String month,
            String selectedClientId,
            List<ContentPlanClientDto> clients,
            int totalPosts,
            int publishedPosts,
            List<PostDto> posts,
            /** «Перевірка в агенції»: is it on, and which formats this person may check. */
            AgencyCheckDto agencyCheck
    ) {
    }

    public record AgencyCheckDto(boolean enabled, List<String> canCheck) {
    }

    /**
     * One row of the section's client picker. It doubles as the plan's filter,
     * so a completed client stays in the list — its months are still readable —
     * and carries {@code archived} instead of being dropped: the picker is the
     * one place the create form can learn that a client takes no new posts
     * (see {@code ../freelance-all/new-requirements.md} #23).
     */
    public record ContentPlanClientDto(
            String id,
            String name,
            /** The client's cooperation is finished («Завершено») — plan nothing new for it. */
            boolean archived
    ) {
    }

    public record PostDto(
            String id,
            String clientId,
            String clientName,
            String type,
            String title,
            LocalDate scheduledDate,
            String status,
            /** Null until a published post is rated — see Post#rate. */
            Integer rating,
            /** Who wrote it. Null for posts created before authorship was recorded. */
            String authorId,
            String authorName,
            /**
             * The post's note (#24) as sanitized HTML, or null when it has
             * none. Safe to put in an editor; still markup, so a client that
             * renders it outside one owns that decision.
             */
            String note,
            /** Where it goes out — {@code SocialPlatform} names; several means cross-posting. */
            List<String> platforms,
            /** The caption the client sees in their cabinet, or null. */
            String caption,
            /** The client's latest answer from their cabinet: APPROVED, CHANGES_REQUESTED or null. */
            String clientDecision,
            String clientComment,
            java.time.Instant clientDecidedAt,
            /** Who on the client's side answered, when the cabinet knows. */
            String clientDecidedBy,
            /** Pictures and videos, in carousel order. */
            List<PostMediaDto> media
    ) {
    }

    /** One picture or video on a post; its bytes are at {@code .../posts/{postId}/media/{id}/content}. */
    public record PostMediaDto(
            String id,
            /** IMAGE or VIDEO. */
            String kind,
            String name,
            String contentType,
            long sizeBytes
    ) {
    }
}
