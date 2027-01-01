package com.frilanceos.backend.meta;

import com.frilanceos.backend.common.security.SecurityUser;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/meta")
public class MetaController {

    private final MetaService service;

    public MetaController(MetaService service) {
        this.service = service;
    }

    @GetMapping("/status")
    public ResponseEntity<MetaService.MetaStatus> status(@AuthenticationPrincipal SecurityUser user) {
        return ResponseEntity.ok(service.status(user));
    }

    @GetMapping("/accounts")
    public ResponseEntity<MetaService.MetaAccounts> accounts(@AuthenticationPrincipal SecurityUser user) {
        return ResponseEntity.ok(service.accounts(user));
    }

    @GetMapping("/clients/{clientId}")
    public ResponseEntity<MetaService.MetaLink> linkOf(@AuthenticationPrincipal SecurityUser user,
                                                       @PathVariable UUID clientId) {
        return ResponseEntity.ok(service.linkOf(user, clientId));
    }

    @PutMapping("/clients/{clientId}")
    public ResponseEntity<MetaService.MetaLink> link(@AuthenticationPrincipal SecurityUser user,
                                                     @PathVariable UUID clientId,
                                                     @RequestBody MetaService.MetaLinkRequest request) {
        return ResponseEntity.ok(service.link(user, clientId, request));
    }

    @PostMapping("/sync")
    public ResponseEntity<MetaService.SyncResult> sync(@AuthenticationPrincipal SecurityUser user) {
        return ResponseEntity.ok(service.sync(user));
    }
}
