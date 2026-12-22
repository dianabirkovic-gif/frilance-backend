package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.contentplan.AgencyCheckService.CheckSettings;
import com.frilanceos.backend.contentplan.AgencyCheckService.UpdateCheckSettings;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Налаштування → «Перевірка в агенції»: on or off, and who checks which format. Owner only. */
@RestController
public class AgencyCheckController {

    private final AgencyCheckService service;

    public AgencyCheckController(AgencyCheckService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/agency/content-check")
    public CheckSettings get(@AuthenticationPrincipal SecurityUser currentUser) {
        return service.settings(currentUser);
    }

    @PutMapping("/api/v1/agency/content-check")
    public CheckSettings update(@AuthenticationPrincipal SecurityUser currentUser,
                                @RequestBody UpdateCheckSettings request) {
        return service.update(currentUser, request);
    }
}
