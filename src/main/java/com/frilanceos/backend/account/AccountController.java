package com.frilanceos.backend.account;

import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/account")
public class AccountController {

    private final AccountDeletionService deletionService;

    public AccountController(AccountDeletionService deletionService) {
        this.deletionService = deletionService;
    }

    /** «Видалити акаунт». A POST rather than a DELETE because it carries the password. */
    @PostMapping("/delete")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal SecurityUser currentUser,
                                       @Valid @RequestBody DeleteAccountRequest request) {
        deletionService.delete(currentUser, request);
        return ResponseEntity.noContent().build();
    }
}
