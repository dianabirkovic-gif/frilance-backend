package com.frilanceos.backend.targets;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignResultsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.BulkCampaignStatsRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignResultRequest;
import com.frilanceos.backend.targets.dto.CampaignRequests.CampaignStatRequest;
import com.frilanceos.backend.targets.dto.CampaignResponse.AnalyticsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignListDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.CampaignStatsDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.ResultRowDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatImportResultDto;
import com.frilanceos.backend.targets.dto.CampaignResponse.StatRowDto;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/target")
public class TargetCampaignController {

    private final TargetCampaignService service;

    public TargetCampaignController(TargetCampaignService service) {
        this.service = service;
    }

    @GetMapping("/campaigns")
    public ResponseEntity<CampaignListDto> list(@AuthenticationPrincipal SecurityUser currentUser,
                                                @RequestParam(required = false) UUID clientId) {
        return ResponseEntity.ok(service.listCampaigns(currentUser, clientId));
    }

    @PostMapping("/campaigns")
    public ResponseEntity<CampaignDto> create(@AuthenticationPrincipal SecurityUser currentUser,
                                              @Valid @RequestBody CampaignRequest request) {
        return ResponseEntity.ok(service.createCampaign(currentUser, request));
    }

    @PutMapping("/campaigns/{id}")
    public ResponseEntity<CampaignDto> update(@AuthenticationPrincipal SecurityUser currentUser,
                                              @PathVariable UUID id, @Valid @RequestBody CampaignRequest request) {
        return ResponseEntity.ok(service.updateCampaign(currentUser, id, request));
    }

    @DeleteMapping("/campaigns/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        service.deleteCampaign(currentUser, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/campaigns/{id}/stats")
    public ResponseEntity<CampaignStatsDto> stats(@AuthenticationPrincipal SecurityUser currentUser,
                                                  @PathVariable UUID id) {
        return ResponseEntity.ok(service.getStats(currentUser, id));
    }

    /** Creates the day's row, or replaces it when that date already has one. */
    @PutMapping("/campaigns/{id}/stats")
    public ResponseEntity<StatRowDto> saveStat(@AuthenticationPrincipal SecurityUser currentUser,
                                               @PathVariable UUID id,
                                               @Valid @RequestBody CampaignStatRequest request) {
        return ResponseEntity.ok(service.saveStat(currentUser, id, request));
    }

    /** An import from an ad cabinet's export: many days, all or nothing; existing dates are replaced. */
    @PutMapping("/campaigns/{id}/stats/bulk")
    public ResponseEntity<StatImportResultDto> importStats(@AuthenticationPrincipal SecurityUser currentUser,
                                                           @PathVariable UUID id,
                                                           @Valid @RequestBody BulkCampaignStatsRequest request) {
        return ResponseEntity.ok(service.importStats(currentUser, id, request));
    }

    @DeleteMapping("/campaigns/{id}/stats/{statId}")
    public ResponseEntity<Void> deleteStat(@AuthenticationPrincipal SecurityUser currentUser,
                                           @PathVariable UUID id, @PathVariable UUID statId) {
        service.deleteStat(currentUser, id, statId);
        return ResponseEntity.noContent().build();
    }

    /** Sales from a shop's or CRM's export file: many periods, all or nothing; the same period is replaced. */
    @PutMapping("/campaigns/{id}/results/bulk")
    public ResponseEntity<StatImportResultDto> importResults(@AuthenticationPrincipal SecurityUser currentUser,
                                                             @PathVariable UUID id,
                                                             @Valid @RequestBody BulkCampaignResultsRequest request) {
        return ResponseEntity.ok(service.importResults(currentUser, id, request));
    }

    /** Sales and revenue the client reported for a period (a day, a week, a month). */
    @PostMapping("/campaigns/{id}/results")
    public ResponseEntity<ResultRowDto> createResult(@AuthenticationPrincipal SecurityUser currentUser,
                                                     @PathVariable UUID id,
                                                     @Valid @RequestBody CampaignResultRequest request) {
        return ResponseEntity.ok(service.createResult(currentUser, id, request));
    }

    @PutMapping("/campaigns/{id}/results/{resultId}")
    public ResponseEntity<ResultRowDto> updateResult(@AuthenticationPrincipal SecurityUser currentUser,
                                                     @PathVariable UUID id, @PathVariable UUID resultId,
                                                     @Valid @RequestBody CampaignResultRequest request) {
        return ResponseEntity.ok(service.updateResult(currentUser, id, resultId, request));
    }

    @DeleteMapping("/campaigns/{id}/results/{resultId}")
    public ResponseEntity<Void> deleteResult(@AuthenticationPrincipal SecurityUser currentUser,
                                             @PathVariable UUID id, @PathVariable UUID resultId) {
        service.deleteResult(currentUser, id, resultId);
        return ResponseEntity.noContent().build();
    }

    /** {@code from} / {@code to} are {@code YYYY-MM-DD}; omitted means the last 30 days. */
    @GetMapping("/analytics")
    public ResponseEntity<AnalyticsDto> analytics(
            @AuthenticationPrincipal SecurityUser currentUser,
            @RequestParam(required = false) UUID clientId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(service.analytics(currentUser, clientId, from, to));
    }
}
