package com.frilanceos.backend.auth;

/**
 * The product sections the owner can grant a team member access to, one per
 * tab in the {@code team.html} access matrix (Клієнти / Контент-план /
 * Таргет / Фінанси / Аналітика).
 *
 * <p>Deliberately not "every nav item": Overview is the landing screen every
 * member needs, and the Team tab itself stays owner-only via
 * {@link RoleAccessPolicy.Access#canManageTeam()} rather than becoming a
 * grantable section — an owner who could grant team management away would be
 * able to grant away their own tenant.
 */
public enum AppSection {
    CLIENTS,
    CONTENT,
    TARGET,
    FINANCE,
    ANALYTICS
}
