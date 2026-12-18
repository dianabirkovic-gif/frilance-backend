package com.frilanceos.backend.finance;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.finance.PaymentReminderService.PaymentSettings;
import com.frilanceos.backend.finance.PaymentReminderService.ReminderSent;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Payment details, the owner's morning mail switch, and «Нагадати клієнту». */
@RestController
public class PaymentReminderController {

    private final PaymentReminderService paymentReminderService;

    public PaymentReminderController(PaymentReminderService paymentReminderService) {
        this.paymentReminderService = paymentReminderService;
    }

    @GetMapping("/api/v1/settings/payments")
    public ResponseEntity<PaymentSettings> getSettings(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(paymentReminderService.getSettings(currentUser));
    }

    @PutMapping("/api/v1/settings/payments")
    public ResponseEntity<PaymentSettings> updateSettings(@AuthenticationPrincipal SecurityUser currentUser,
                                                          @RequestBody PaymentSettings request) {
        return ResponseEntity.ok(paymentReminderService.updateSettings(currentUser, request));
    }

    @PostMapping("/api/v1/finance/entries/{id}/remind-client")
    public ResponseEntity<ReminderSent> remindClient(@AuthenticationPrincipal SecurityUser currentUser,
                                                     @PathVariable UUID id) {
        return ResponseEntity.ok(paymentReminderService.remindClient(currentUser, id));
    }
}
