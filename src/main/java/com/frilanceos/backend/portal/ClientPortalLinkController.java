package com.frilanceos.backend.portal;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.portal.PortalDtos.PortalLinkDto;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The agency makes, replaces or switches off a client's cabinet link from the client card. */
@RestController
@RequestMapping("/api/v1/clients/{clientId}/portal-link")
public class ClientPortalLinkController {

    private final ClientPortalService portalService;

    public ClientPortalLinkController(ClientPortalService portalService) {
        this.portalService = portalService;
    }

    @GetMapping
    public ResponseEntity<PortalLinkDto> get(@AuthenticationPrincipal SecurityUser currentUser,
                                             @PathVariable UUID clientId) {
        return ResponseEntity.ok(portalService.getLink(currentUser, clientId));
    }

    @PostMapping
    public ResponseEntity<PortalLinkDto> create(@AuthenticationPrincipal SecurityUser currentUser,
                                                @PathVariable UUID clientId) {
        return ResponseEntity.ok(portalService.createLink(currentUser, clientId));
    }

    @DeleteMapping
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal SecurityUser currentUser,
                                       @PathVariable UUID clientId) {
        portalService.revokeLink(currentUser, clientId);
        return ResponseEntity.noContent().build();
    }
}
