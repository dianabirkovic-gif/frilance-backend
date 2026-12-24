package com.frilanceos.backend.team;

import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.team.dto.DeactivateMemberRequest;
import com.frilanceos.backend.team.dto.DeactivateMemberResponse;
import com.frilanceos.backend.team.dto.InviteTeamMemberRequest;
import com.frilanceos.backend.team.dto.InviteTeamMemberResponse;
import com.frilanceos.backend.team.dto.TeamMemberResponse;
import com.frilanceos.backend.team.dto.UpdateMemberAccessRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/team")
public class TeamController {

    private final TeamService teamService;

    public TeamController(TeamService teamService) {
        this.teamService = teamService;
    }

    @GetMapping
    public ResponseEntity<List<TeamMemberResponse>> listTeam(@AuthenticationPrincipal SecurityUser currentUser) {
        return ResponseEntity.ok(teamService.listTeam(currentUser));
    }

    @PostMapping("/invite")
    public ResponseEntity<InviteTeamMemberResponse> invite(@AuthenticationPrincipal SecurityUser currentUser,
                                                             @Valid @RequestBody InviteTeamMemberRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(teamService.invite(currentUser, request));
    }

    @PatchMapping("/{id}/access")
    public ResponseEntity<TeamMemberResponse> updateAccess(@AuthenticationPrincipal SecurityUser currentUser,
                                                             @PathVariable UUID id,
                                                             @Valid @RequestBody UpdateMemberAccessRequest request) {
        return ResponseEntity.ok(teamService.updateAccess(currentUser, id, request));
    }

    public record NormRequest(Integer norm) {
    }

    @PatchMapping("/{id}/norm")
    public ResponseEntity<TeamMemberResponse> updateNorm(@AuthenticationPrincipal SecurityUser currentUser,
                                                         @PathVariable UUID id, @RequestBody NormRequest request) {
        return ResponseEntity.ok(teamService.updateNorm(currentUser, id, request.norm()));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<DeactivateMemberResponse> deactivate(@AuthenticationPrincipal SecurityUser currentUser,
                                                               @PathVariable UUID id,
                                                               @RequestBody(required = false) DeactivateMemberRequest request) {
        return ResponseEntity.ok(teamService.deactivate(currentUser, id, request));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<TeamMemberResponse> reactivate(@AuthenticationPrincipal SecurityUser currentUser,
                                                         @PathVariable UUID id) {
        return ResponseEntity.ok(teamService.reactivate(currentUser, id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@AuthenticationPrincipal SecurityUser currentUser, @PathVariable UUID id) {
        teamService.revoke(currentUser, id);
        return ResponseEntity.noContent().build();
    }
}
