package com.frilanceos.backend.team.dto;

/**
 * The removed member as the roster now shows them, how many clients they were staffed on, and
 * who took those over ({@code replacementName} null when nobody did).
 */
public record DeactivateMemberResponse(TeamMemberResponse member, int clientCount, String replacementName) {
}
