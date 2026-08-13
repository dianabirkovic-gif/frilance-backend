package com.frilanceos.backend.auth;

/**
 * ACTIVE accounts can log in normally. INVITED accounts exist (so the owner
 * can see and manage them as pending team members) but were created without
 * a real password — see {@code TeamService#invite} — and can only become
 * ACTIVE via {@code AuthService#claimInvite}.
 */
public enum UserStatus {
    ACTIVE,
    INVITED
}
