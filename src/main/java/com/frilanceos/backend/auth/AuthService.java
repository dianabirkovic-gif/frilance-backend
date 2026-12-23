package com.frilanceos.backend.auth;

import com.frilanceos.backend.auth.dto.AuthResponse;
import com.frilanceos.backend.auth.dto.ClaimInviteRequest;
import com.frilanceos.backend.auth.dto.CurrentUserResponse;
import com.frilanceos.backend.auth.dto.LoginRequest;
import com.frilanceos.backend.auth.dto.RegisterRequest;
import com.frilanceos.backend.billing.SubscriptionService;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.JwtService;
import com.frilanceos.backend.common.security.SecurityUser;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implements FR-01 (freelancer self-registration/login). Agency-role login
 * (FR-02: owner email/password, PM email/password, SMM/targetolog shared team
 * password + anonymous session) is intentionally not implemented yet — see
 * the {@code agency} package and this repo's CLAUDE.md.
 */
@Service
public class AuthService {

    private final UserAccountRepository userAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AccessService accessService;
    private final LoginThrottle loginThrottle;
    private final SubscriptionService subscriptionService;

    /**
     * A real bcrypt hash of a value nobody knows, compared against whenever
     * there is no genuine hash to compare against. Without it the expensive
     * comparison only runs when the account exists, and the difference in
     * response time answers the question the identical error message is
     * there to refuse — see {@link #verify}.
     */
    private final String decoyHash;

    public AuthService(UserAccountRepository userAccountRepository, PasswordEncoder passwordEncoder,
                        JwtService jwtService, AccessService accessService, LoginThrottle loginThrottle,
                        SubscriptionService subscriptionService) {
        this.userAccountRepository = userAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.accessService = accessService;
        this.loginThrottle = loginThrottle;
        this.subscriptionService = subscriptionService;
        this.decoyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Constant-work credential check: always runs one bcrypt comparison,
     * whether or not {@code storedHash} exists, so "no such account", "not in
     * a claimable state" and "wrong secret" all cost the same. Returns false
     * for an absent hash — the decoy can never match, since the value it was
     * built from is discarded.
     */
    private boolean verify(String presented, String storedHash) {
        boolean matches = passwordEncoder.matches(presented, storedHash != null ? storedHash : decoyHash);
        return storedHash != null && matches;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        // Stored lower-cased, and compared case-insensitively, so "A@x.com" and
        // "a@x.com" cannot become two accounts.
        String email = normalize(request.email());
        if (userAccountRepository.existsByEmailIgnoreCase(email)) {
            throw ApiException.conflict("Email is already registered");
        }

        Role role = switch (request.workMode()) {
            case FREELANCER -> Role.FREELANCER;
            case AGENCY -> Role.OWNER;
        };

        UserAccount user = new UserAccount(
                email,
                passwordEncoder.encode(request.password()),
                request.fullName(),
                role,
                request.workMode(),
                null);
        try {
            userAccountRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException raced) {
            // Two simultaneous registrations passed the check above; the unique index decided.
            throw ApiException.conflict("Email is already registered");
        }
        subscriptionService.startTrial(user);

        return toAuthResponse(user);
    }

    /**
     * No special-case message for an INVITED account: it has a random,
     * unguessable placeholder password hash (see {@code TeamService#invite}),
     * so the ordinary password check below already fails for it — same
     * generic message as any other wrong-password attempt. Deliberately not
     * distinguishing "wrong password" from "still an unclaimed invite" here,
     * since the latter would let anyone probe which emails have a pending
     * invite (see freelance-all/new-requirements.md's invite-token follow-up).
     *
     * <p>The identical message is only half of that promise: an unknown email
     * that returned before doing any bcrypt work was still distinguishable by
     * how fast it came back. {@link #verify} makes both paths cost the same.
     */
    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        requireNotThrottled(request.email());
        UserAccount user = findAccount(request.email());

        if (!verify(request.password(), user != null ? user.getPasswordHash() : null)) {
            loginThrottle.recordFailure(request.email());
            throw ApiException.unauthorized("Invalid email or password");
        }

        loginThrottle.recordSuccess(request.email());
        if (user.getStatus() == UserStatus.DEACTIVATED) {
            // Only after the right password, so it says nothing about an account to a stranger.
            throw ApiException.forbidden("Access to this agency was closed by its owner")
                    .withCode("ACCOUNT_DEACTIVATED");
        }
        return toAuthResponse(user);
    }

    /**
     * Activates a team member invited by {@code TeamService#invite}: sets
     * their real password, auto-logs them in. Requires the one-time token
     * from the invite response, not just the email.
     *
     * <p>The token was added because {@code GET /api/v1/team} showed every
     * pending invitee's email to any authenticated member, making the email
     * useless as a secret. That endpoint is owner-only now, which removes
     * that particular disclosure but not the reason for the token: an email
     * address is guessable, relayed out of band, and often public. It stays
     * the thing that proves the claimant is the invitee.
     *
     * <p>Every failure path (unknown email,
     * already-claimed, wrong token) returns the identical generic message so
     * none of them can be distinguished from the outside.
     *
     * <p>Identical in timing as well as in wording. Short-circuiting on the
     * status check meant bcrypt only ran when the email really did have a
     * pending invite, so a slow rejection said "yes, and it is still
     * unclaimed" — the claim-status oracle this endpoint exists to deny, and
     * a signal telling an attacker exactly when to start racing the invitee.
     * {@link #verify} runs the same work either way.
     */
    @Transactional
    public AuthResponse claimInvite(ClaimInviteRequest request) {
        // A code copied from a chat on a phone often brings a space or a line break with it.
        String email = request.email().trim();
        String token = request.token().strip();
        requireNotThrottled(email);
        UserAccount user = findAccount(email);
        boolean claimable = user != null && user.getStatus() == UserStatus.INVITED;

        if (!verify(token, claimable ? user.getInviteTokenHash() : null)) {
            loginThrottle.recordFailure(email);
            throw ApiException.badRequest("Invalid or already-used invite");
        }
        loginThrottle.recordSuccess(email);

        user.activate(passwordEncoder.encode(request.password()));

        return toAuthResponse(user);
    }

    /**
     * Lets a client re-read its own profile without logging in again — the
     * only way it learns that the owner changed its section grants, since
     * those aren't a JWT claim (see {@code AccessService}).
     */
    @Transactional(readOnly = true)
    public CurrentUserResponse me(SecurityUser currentUser) {
        UserAccount user = userAccountRepository.findById(currentUser.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
        return new CurrentUserResponse(user.getFullName(), user.getRole(),
                accessService.accessFor(currentUser).levels());
    }

    private void requireNotThrottled(String email) {
        if (loginThrottle.isBlocked(email)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.");
        }
    }

    /** Exact match first (accounts created before emails were normalized), then case-insensitive. */
    private UserAccount findAccount(String email) {
        return userAccountRepository.findByEmail(email)
                .or(() -> userAccountRepository.findFirstByEmailIgnoreCase(email.trim()))
                .orElse(null);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private AuthResponse toAuthResponse(UserAccount user) {
        return new AuthResponse(jwtService.issueAccessToken(user), user.getFullName(), user.getRole(),
                effectiveAccess(user).levels());
    }

    /**
     * An OWNER/FREELANCER has no stored grants — they own the tenant and get
     * everything. Mirrors {@code AccessService#accessFor}, which is the
     * enforcing side of the same rule; this one works from the entity because
     * login happens before there is a {@code SecurityUser} to ask about.
     */
    private MemberAccess effectiveAccess(UserAccount user) {
        return RoleAccessPolicy.forRole(user.getRole()).ownsTenant()
                ? MemberAccess.uniform(AccessLevel.FULL)
                : user.getAccess();
    }
}