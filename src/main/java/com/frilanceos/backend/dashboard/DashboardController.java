package com.frilanceos.backend.dashboard;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** «Реєстр подій» for one month, {@code month} as 2026-12; the current month when absent. */
    @GetMapping("/events")
    public ResponseEntity<java.util.List<com.frilanceos.backend.dashboard.dto.DashboardOverviewResponse.LedgerEntryDto>> events(
            @AuthenticationPrincipal SecurityUser currentUser,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String month) {
        java.time.YearMonth parsed;
        try {
            parsed = month == null ? java.time.YearMonth.now(java.time.ZoneId.of("Europe/Kyiv"))
                    : java.time.YearMonth.parse(month);
        } catch (java.time.format.DateTimeParseException e) {
            throw com.frilanceos.backend.common.exception.ApiException.badRequest("Month must look like 2026-12");
        }
        return ResponseEntity.ok(dashboardService.eventLedgerFor(currentUser, parsed));
    }

    @GetMapping("/overview")
    public ResponseEntity<DashboardOverviewResponse> getOverview(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(dashboardService.getOverview(currentUser));
    }
}