package com.frilanceos.backend.auth;

import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.ClaimInviteRequest;
import com.frilanceos.backend.auth.dto.CurrentUserResponse;
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.PasswordResetConfirmRequest;
import com.frilanceos.backend.auth.dto.PasswordResetRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.common.security.SecurityUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;

    public AuthController(AuthService authService, PasswordResetService passwordResetService) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/claim-invite")
    public ResponseEntity<AuthResponse> claimInvite(@Valid @RequestBody ClaimInviteRequest request) {
        return ResponseEntity.ok(authService.claimInvite(request));
    }

    /** Always 204, whether or not the account exists — see PasswordResetService. */
    @PostMapping("/password-reset/request")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        passwordResetService.requestReset(request.email());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmRequest request) {
        passwordResetService.confirmReset(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    /** The one endpoint under {@code /auth} that requires a token — see SecurityConfig. */
    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponse> me(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(authService.me(currentUser));
    }
}