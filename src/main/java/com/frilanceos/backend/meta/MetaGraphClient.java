package com.frilanceos.backend.meta;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** The few Meta Graph API reads Vedy makes, behind an interface so tests never reach the network. */
public interface MetaGraphClient {

    /** Whether META_ACCESS_TOKEN is set on the server. */
    boolean isConfigured();

    /** Ad accounts the token may read, e.g. {@code act_123} and its name. */
    List<MetaAsset> adAccounts();

    /** Instagram professional accounts linked to Pages the token may read. */
    List<MetaAsset> instagramAccounts();

    /** One row per campaign per day with numbers, for {@code from}..{@code to} inclusive. */
    List<CampaignDay> campaignDays(String adAccountId, LocalDate from, LocalDate to);

    record MetaAsset(String id, String name) {
    }

    record CampaignDay(String campaignId, String campaignName, LocalDate date, BigDecimal spend, long impressions,
                       long reach, long clicks, long leads, BigDecimal revenue) {
    }
}
