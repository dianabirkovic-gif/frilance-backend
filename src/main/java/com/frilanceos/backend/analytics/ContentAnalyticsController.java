package com.frilanceos.backend.analytics;

import com.frilanceos.backend.analytics.ContentAnalyticsService.ContentAnalytics;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** «Аналітика» → content: {@code month} as 2026-12 (this month when absent), one client or all visible. */
@RestController
public class ContentAnalyticsController {

    private final ContentAnalyticsService service;

    public ContentAnalyticsController(ContentAnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/analytics/content")
    public ContentAnalytics content(@AuthenticationPrincipal SecurityUser currentUser,
                                    @RequestParam(required = false) String month,
                                    @RequestParam(required = false) UUID clientId) {
        YearMonth parsed;
        try {
            parsed = month == null ? YearMonth.now(ZoneId.of("Europe/Kyiv")) : YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("Month must look like 2026-12");
        }
        return service.forMonth(currentUser, parsed, clientId);
    }
}
