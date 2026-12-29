package com.frilanceos.backend.legal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Who owns the service, for the public terms and privacy pages (/terms, /privacy). The law wants
 * these details on the pages, but the code is public on GitHub, so they live only in the server's
 * settings (LEGAL_OWNER_NAME, LEGAL_OWNER_TAX_ID, LEGAL_OWNER_ADDRESS; Diana, Dec 29: «Тільки на
 * сервері») and the page fills them in. Empty values come back as null.
 */
@RestController
@RequestMapping("/api/v1/legal")
public class LegalOwnerController {

    public record LegalOwner(String name, String taxId, String address) {
    }

    private final LegalOwner owner;

    public LegalOwnerController(@Value("${app.legal.owner-name:}") String name,
                                @Value("${app.legal.owner-tax-id:}") String taxId,
                                @Value("${app.legal.owner-address:}") String address) {
        this.owner = new LegalOwner(clean(name), clean(taxId), clean(address));
    }

    @GetMapping("/owner")
    public ResponseEntity<LegalOwner> owner() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic()).body(owner);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
