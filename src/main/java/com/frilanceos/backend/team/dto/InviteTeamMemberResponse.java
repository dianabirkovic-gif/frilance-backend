package com.frilanceos.backend.team.dto;

/**
 * Returned only by {@code POST /api/v1/team/invite} — the one and only time
 * the raw invite token is ever transmitted. {@code GET /api/v1/team} returns
 * plain {@link TeamMemberResponse}, which deliberately has no token field:
 * the owner must relay {@code inviteToken} to the invitee out-of-band right
 * now, since it cannot be recovered later (only the bcrypt hash is stored).
 */
public record InviteTeamMemberResponse(TeamMemberResponse member, String inviteToken) {
}
