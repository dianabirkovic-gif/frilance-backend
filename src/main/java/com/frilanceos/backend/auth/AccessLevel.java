package com.frilanceos.backend.auth;

/**
 * What a team member may do in one {@link AppSection}. Set per member by the
 * agency owner at invite time and editable afterwards — see
 * {@code TeamService#invite} / {@code TeamService#updateAccess}.
 *
 * <ul>
 *   <li>{@code NONE} — the tab is not reachable at all: the section's read
 *       endpoints 403 and the frontend hides the nav item.</li>
 *   <li>{@code READ} — the tab opens, but every create/update/delete in it
 *       is rejected.</li>
 *   <li>{@code FULL} — read plus create/update/delete.</li>
 * </ul>
 */
public enum AccessLevel {
    NONE,
    READ,
    FULL;

    public boolean canView() {
        return this != NONE;
    }

    public boolean canEdit() {
        return this == FULL;
    }
}
