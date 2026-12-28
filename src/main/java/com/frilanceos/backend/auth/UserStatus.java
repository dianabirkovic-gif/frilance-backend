package com.frilanceos.backend.auth;

/**
 * ACTIVE accounts can log in normally. INVITED accounts exist (so the owner
 * can see and manage them as pending team members) but were created without
 * a real password — see {@code TeamService#invite} — and can only become
 * ACTIVE via {@code AuthService#claimInvite}.
 */
public enum UserStatus {
    ACTIVE,
    INVITED,
    /**
     * Removed from the team by the owner («Виключити працівника»): cannot sign in, and a token
     * issued before stops working on its next request. Everything the person filled in stays.
     * The owner can give access back ({@code TeamService#reactivate}).
     */
    DEACTIVATED,
    /**
     * The person deleted their account («Видалити акаунт», {@code AccountDeletionService}): it
     * is closed at once, like {@link #DEACTIVATED}, and its data goes 30 days later.
     */
    DELETED
}
