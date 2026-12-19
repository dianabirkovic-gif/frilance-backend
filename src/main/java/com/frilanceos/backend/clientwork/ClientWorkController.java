package com.frilanceos.backend.clientwork;

import com.frilanceos.backend.clientwork.ClientWorkDtos.AgreementDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.AgreementUpdate;
import com.frilanceos.backend.clientwork.ClientWorkDtos.ClientRequestDto;
import com.frilanceos.backend.clientwork.ClientWorkDtos.RequestStatusUpdate;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The team's side of a client's requests and agreements. The cabinet's side lives in ClientPortalController. */
@RestController
public class ClientWorkController {

    private final ClientWorkService service;

    public ClientWorkController(ClientWorkService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/clients/{clientId}/requests")
    public List<ClientRequestDto> requests(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId) {
        return service.listRequests(currentUser, clientId);
    }

    @PatchMapping("/api/v1/client-requests/{id}")
    public ClientRequestDto updateStatus(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id,
                                         @Valid @RequestBody RequestStatusUpdate update) {
        return service.updateRequestStatus(currentUser, id, update);
    }

    @GetMapping("/api/v1/clients/{clientId}/agreement")
    public AgreementDto agreement(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId) {
        return service.getAgreement(currentUser, clientId);
    }

    @PutMapping("/api/v1/clients/{clientId}/agreement")
    public AgreementDto saveAgreement(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                      @Valid @RequestBody AgreementUpdate update) {
        return service.saveAgreement(currentUser, clientId, update);
    }
}
