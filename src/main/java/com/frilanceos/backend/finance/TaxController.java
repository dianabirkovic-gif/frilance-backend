package com.frilanceos.backend.finance;

import com.frilanceos.backend.common.security.SecurityUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The tax helper in «Фінанси»: the owner's status, this month's taxes, the year's limit and what falls due. */
@RestController
public class TaxController {

    /** {@code schedule} is MONTHLY or QUARTERLY; left out, the current one stays. */
    public record TaxStatusRequest(String status, String schedule) {
    }

    private final TaxService taxService;

    public TaxController(TaxService taxService) {
        this.taxService = taxService;
    }

    @GetMapping("/api/v1/finance/tax")
    public TaxService.TaxProfile get(@AuthenticationPrincipal SecurityUser currentUser) {
        return taxService.profile(currentUser);
    }

    @PutMapping("/api/v1/finance/tax")
    public TaxService.TaxProfile set(@AuthenticationPrincipal SecurityUser currentUser,
                                     @RequestBody TaxStatusRequest request) {
        return taxService.setStatus(currentUser, request.status(), request.schedule());
    }
}
