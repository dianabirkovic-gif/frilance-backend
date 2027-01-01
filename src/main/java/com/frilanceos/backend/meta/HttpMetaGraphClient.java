package com.frilanceos.backend.meta;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Reads Meta's Graph API with the server's system-user token (META_ACCESS_TOKEN): read-only
 * permissions, set up in Diana's Business Manager. The token travels in a header, never in a
 * URL, so it can't end up in a log line.
 */
@Component
public class HttpMetaGraphClient implements MetaGraphClient {

    /** Meta counts a lead under several names; the first one present wins, so none is counted twice. */
    private static final List<String> LEAD_ACTIONS =
            List.of("lead", "onsite_conversion.lead_grouped", "offsite_conversion.fb_pixel_lead");
    private static final List<String> PURCHASE_VALUES =
            List.of("omni_purchase", "purchase", "offsite_conversion.fb_pixel_purchase");
    private static final Set<String> GRAPH_HOSTS = Set.of("graph.facebook.com");
    private static final int MAX_PAGES = 50;

    private final String token;
    private final String base;
    private final RestClient http;

    public HttpMetaGraphClient(@Value("${app.meta.access-token:}") String token,
                               @Value("${app.meta.api-version:v22.0}") String apiVersion) {
        this.token = token == null ? "" : token.strip();
        this.base = "https://graph.facebook.com/" + apiVersion.strip();
        java.net.http.HttpClient jdk = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean isConfigured() {
        return !token.isEmpty();
    }

    @Override
    public List<MetaAsset> adAccounts() {
        List<MetaAsset> result = new ArrayList<>();
        for (JsonNode row : pages(URI.create(base + "/me/adaccounts?fields=id,name&limit=100"))) {
            result.add(new MetaAsset(row.path("id").asText(), row.path("name").asText("")));
        }
        return result;
    }

    @Override
    public List<MetaAsset> instagramAccounts() {
        List<MetaAsset> result = new ArrayList<>();
        URI uri = URI.create(base + "/me/accounts?fields=name,instagram_business_account%7Bid,username%7D&limit=100");
        for (JsonNode page : pages(uri)) {
            JsonNode ig = page.path("instagram_business_account");
            if (ig.hasNonNull("id")) {
                String username = ig.path("username").asText("");
                result.add(new MetaAsset(ig.path("id").asText(),
                        username.isEmpty() ? page.path("name").asText("") : "@" + username));
            }
        }
        return result;
    }

    @Override
    public List<CampaignDay> campaignDays(String adAccountId, LocalDate from, LocalDate to) {
        URI uri = UriComponentsBuilder.fromUriString(base + "/" + adAccountId + "/insights")
                .queryParam("level", "campaign")
                .queryParam("time_increment", "1")
                .queryParam("time_range", "{\"since\":\"" + from + "\",\"until\":\"" + to + "\"}")
                .queryParam("fields", "campaign_id,campaign_name,spend,impressions,reach,clicks,actions,action_values")
                .queryParam("limit", "500")
                .encode()
                .build()
                .toUri();
        List<CampaignDay> result = new ArrayList<>();
        for (JsonNode row : pages(uri)) {
            result.add(new CampaignDay(
                    row.path("campaign_id").asText(),
                    row.path("campaign_name").asText(""),
                    LocalDate.parse(row.path("date_start").asText()),
                    decimal(row.path("spend")),
                    row.path("impressions").asLong(0),
                    row.path("reach").asLong(0),
                    row.path("clicks").asLong(0),
                    first(row.path("actions"), LEAD_ACTIONS).longValue(),
                    first(row.path("action_values"), PURCHASE_VALUES)));
        }
        return result;
    }

    /** Follows Meta's paging.next, only while it stays on Meta's own API host. */
    private List<JsonNode> pages(URI start) {
        List<JsonNode> rows = new ArrayList<>();
        URI next = start;
        for (int page = 0; next != null && page < MAX_PAGES; page++) {
            JsonNode body = http.get()
                    .uri(next)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(JsonNode.class);
            if (body == null) {
                break;
            }
            body.path("data").forEach(rows::add);
            String link = body.path("paging").path("next").asText("");
            next = null;
            if (!link.isEmpty()) {
                URI candidate = URI.create(link);
                if ("https".equals(candidate.getScheme()) && GRAPH_HOSTS.contains(candidate.getHost())) {
                    next = candidate;
                }
            }
        }
        return rows;
    }

    private static BigDecimal decimal(JsonNode node) {
        String text = node.asText("");
        try {
            return text.isEmpty() ? BigDecimal.ZERO : new BigDecimal(text);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static BigDecimal first(JsonNode actions, List<String> types) {
        for (String type : types) {
            for (JsonNode action : actions) {
                if (type.equals(action.path("action_type").asText())) {
                    return decimal(action.path("value"));
                }
            }
        }
        return BigDecimal.ZERO;
    }
}
