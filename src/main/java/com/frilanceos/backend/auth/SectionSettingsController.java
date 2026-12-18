package com.frilanceos.backend.auth;

import com.frilanceos.backend.common.security.SecurityUser;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Which sections are on for this tenant — see {@link SectionSwitches}. */
@RestController
@RequestMapping("/api/v1/settings/sections")
public class SectionSettingsController {

    public record UpdateSectionsRequest(List<AppSection> disabled) {
    }

    private final SectionSwitches sectionSwitches;

    public SectionSettingsController(SectionSwitches sectionSwitches) {
        this.sectionSwitches = sectionSwitches;
    }

    @GetMapping
    public ResponseEntity<SectionSwitches.SectionSettings> get(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(sectionSwitches.get(currentUser));
    }

    @PutMapping
    public ResponseEntity<SectionSwitches.SectionSettings> update(@AuthenticationPrincipal SecurityUser currentUser,
                                                                  @RequestBody UpdateSectionsRequest request) {
        return ResponseEntity.ok(sectionSwitches.update(currentUser, request.disabled()));
    }
}
