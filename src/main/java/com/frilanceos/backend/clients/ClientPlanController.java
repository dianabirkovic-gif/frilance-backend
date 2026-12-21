package com.frilanceos.backend.clients;

import com.frilanceos.backend.clients.dto.ClientMonthMarkRequest;
import com.frilanceos.backend.clients.dto.ClientPlanResponse;
import com.frilanceos.backend.clients.dto.UpdateClientPackageRequest;
import com.frilanceos.backend.clients.dto.UpdateClientStageRequest;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The client card's path, package and month of work — see {@link ClientMonthService}. */
@RestController
@RequestMapping("/api/v1/clients/{id}")
public class ClientPlanController {

    private final ClientMonthService monthService;

    public ClientPlanController(ClientMonthService monthService) {
        this.monthService = monthService;
    }

    @GetMapping("/plan")
    public ClientPlanResponse plan(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        return monthService.plan(currentUser, id);
    }

    @PutMapping("/package")
    public ClientPlanResponse updatePackage(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id,
                                            @Valid @RequestBody UpdateClientPackageRequest request) {
        return monthService.updatePackage(currentUser, id, request);
    }

    @PutMapping("/stage")
    public ClientPlanResponse updateStage(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id,
                                          @Valid @RequestBody UpdateClientStageRequest request) {
        return monthService.updateStage(currentUser, id, request);
    }

    @PostMapping("/month/marks")
    public ClientPlanResponse mark(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id,
                                   @Valid @RequestBody ClientMonthMarkRequest request) {
        return monthService.mark(currentUser, id, request);
    }
}
