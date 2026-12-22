package com.frilanceos.backend.portal;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.portal.PortalDtos.PortalPersonDto;
import com.frilanceos.backend.portal.PortalDtos.PortalPersonRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The people on a client's side who have the cabinet, each with their own link and access. The
 * agency adds them, changes what they may do, replaces a link or switches it off, from the client card.
 */
@RestController
@RequestMapping("/api/v1/clients/{clientId}/portal-people")
public class ClientPortalLinkController {

    private final ClientPortalService portalService;

    public ClientPortalLinkController(ClientPortalService portalService) {
        this.portalService = portalService;
    }

    @GetMapping
    public List<PortalPersonDto> list(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId) {
        return portalService.listPeople(currentUser, clientId);
    }

    @PostMapping
    public PortalPersonDto add(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                               @Valid @RequestBody PortalPersonRequest request) {
        return portalService.addPerson(currentUser, clientId, request);
    }

    @PutMapping("/{personId}")
    public PortalPersonDto update(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                  @PathVariable UUID personId, @Valid @RequestBody PortalPersonRequest request) {
        return portalService.updatePerson(currentUser, clientId, personId, request);
    }

    @PostMapping("/{personId}/renew")
    public PortalPersonDto renew(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                 @PathVariable UUID personId) {
        return portalService.renewPerson(currentUser, clientId, personId);
    }

    @DeleteMapping("/{personId}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID clientId,
                                       @PathVariable UUID personId) {
        portalService.removePerson(currentUser, clientId, personId);
        return ResponseEntity.noContent().build();
    }
}
