package com.frilanceos.backend.billing;

import com.frilanceos.backend.billing.dto.FeedbackRequest;
import com.frilanceos.backend.billing.dto.SubscriptionResponse;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Plan and trial for the caller's tenant, and in-app reviews. Open to every signed-in member. */
@RestController
@RequestMapping("/api/v1/billing")
public class BillingController {

    private final SubscriptionService subscriptionService;

    public BillingController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @GetMapping("/subscription")
    public ResponseEntity<SubscriptionResponse> subscription(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(subscriptionService.current(currentUser.getTenantId()));
    }

    @PostMapping("/feedback")
    public ResponseEntity<SubscriptionResponse> feedback(@AuthenticationPrincipal SecurityUser currentUser,
                                                         @Valid @RequestBody FeedbackRequest request) {
        return ResponseEntity.ok(subscriptionService.leaveFeedback(currentUser.getTenantId(),
                currentUser.getUserId(), request.text()));
    }
}
