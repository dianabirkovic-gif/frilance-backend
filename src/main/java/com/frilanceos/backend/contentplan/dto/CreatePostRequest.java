package com.frilanceos.backend.contentplan.dto;

import com.frilanceos.backend.contentplan.PostStatus;
import com.frilanceos.backend.contentplan.PostType;
import com.frilanceos.backend.contentplan.SocialPlatform;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * FR-08's "додати публікацію": client, date, type, тема. {@code status} is
 * optional — a new post is DRAFT ("заплановано") unless the caller says
 * otherwise, per the FR's default.
 */
public record CreatePostRequest(
        @NotNull UUID clientId,
        @NotNull PostType type,
        @NotBlank @Size(max = 255) String title,
        @NotNull LocalDate scheduledDate,
        PostStatus status,
        /**
         * Optional rich-text note (#24). HTML from the browser's editor, so it
         * is sanitized to an allowlist before it is stored — see
         * {@code PostNoteSanitizer}, which is also where the real length limit
         * lives — it has to be measured on the sanitized output, since escaping
         * inflates the text. This bound is only a guard on how much markup the
         * server will agree to parse; a note under it can still be rejected as
         * too long once formatted.
         */
        @Size(max = 100000) String note,
        @Size(max = 8) List<SocialPlatform> platforms,
        /** The caption the client sees in their cabinet; plain text. */
        @Size(max = 5000) String caption
) {
}
