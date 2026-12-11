package com.liveops.modules.organizations;

import com.liveops.modules.organizations.TeamService.*;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/teams")
public class TeamController {

    private final TeamService teamService;

    public TeamController(TeamService teamService) {
        this.teamService = teamService;
    }

    @GetMapping
    public List<TeamView> list(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return teamService.listTeams(principal.tenantId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public TeamView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateTeamRequest request
    ) {
        return teamService.createTeam(principal, request);
    }

    @GetMapping("/{teamId}/members")
    public List<TeamMemberView> members(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID teamId
    ) {
        return teamService.listMembers(principal.tenantId(), teamId);
    }

    @PostMapping("/{teamId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public TeamMemberView addMember(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID teamId,
            @Valid @RequestBody AddTeamMemberRequest request
    ) {
        return teamService.addMember(principal, teamId, request);
    }

    @DeleteMapping("/{teamId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public void removeMember(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID teamId,
            @PathVariable UUID userId
    ) {
        teamService.removeMember(principal, teamId, userId);
    }
}
