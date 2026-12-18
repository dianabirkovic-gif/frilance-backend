package com.frilanceos.backend.targets.dto;

import com.frilanceos.backend.targets.CampaignPlatform;
import com.frilanceos.backend.targets.CampaignStatus;
import com.frilanceos.backend.targets.FunnelOutcome;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Request bodies for campaigns and their daily stats. */
public final class CampaignRequests {

    private CampaignRequests() {
    }

    /** Create and update share one shape: a full replacement, so every field is sent. */
    public record CampaignRequest(
            @NotNull UUID clientId,
            @NotBlank @Size(max = 255) String name,
            @NotNull CampaignPlatform platform,
            CampaignStatus status,
            @NotNull LocalDate startDate,
            LocalDate endDate,
            @PositiveOrZero BigDecimal budget,
            /** A funnel from the library, by its id; null for none. */
            @Pattern(regexp = "^[a-z0-9.-]{1,64}$") String funnelKey,
            FunnelOutcome funnelOutcome,
            @Size(max = 500) String funnelNote,
            /** The dates the ads ran when the funnel was judged; needed with an outcome. */
            LocalDate funnelFrom,
            LocalDate funnelTo
    ) {
        /** A campaign without a funnel. */
        public CampaignRequest(UUID clientId, String name, CampaignPlatform platform, CampaignStatus status,
                               LocalDate startDate, LocalDate endDate, BigDecimal budget) {
            this(clientId, name, platform, status, startDate, endDate, budget, null, null, null, null, null);
        }
    }

    /**
     * One day of one campaign. Saving a date that already has a row replaces it,
     * so correcting a typo is the same call as entering the day.
     */
    public record CampaignStatRequest(
            @NotNull LocalDate statDate,
            @NotNull @PositiveOrZero BigDecimal spend,
            @NotNull @PositiveOrZero Long impressions,
            @NotNull @PositiveOrZero Long reach,
            @NotNull @PositiveOrZero Long clicks,
            @NotNull @PositiveOrZero Long leads,
            @PositiveOrZero BigDecimal revenue
    ) {
    }

    /**
     * Many days at once — an import from an ad cabinet's export. All or nothing: one
     * bad row rejects the whole request, so a half-imported period never has to be
     * untangled. At most {@value #MAX_IMPORT_ROWS} days, and each date at most once.
     */
    public record BulkCampaignStatsRequest(
            @NotEmpty @Size(max = MAX_IMPORT_ROWS) List<@Valid @NotNull CampaignStatRequest> rows
    ) {
    }

    /**
     * Sales from a file (a shop's or CRM's export), usually one row per day. All or nothing;
     * a row whose period matches an existing one replaces it, so the same file can be loaded twice.
     */
    public record BulkCampaignResultsRequest(
            @NotEmpty @Size(max = MAX_IMPORT_ROWS) List<@Valid @NotNull CampaignResultRequest> rows
    ) {
    }

    /** Sales and revenue over a period: a day, a week or a month. Both dates are inclusive. */
    public record CampaignResultRequest(
            @NotNull LocalDate periodFrom,
            @NotNull LocalDate periodTo,
            @NotNull @PositiveOrZero Long sales,
            @NotNull @PositiveOrZero BigDecimal revenue
    ) {
    }

    /** A bit over a year of daily rows. */
    public static final int MAX_IMPORT_ROWS = 400;
}
