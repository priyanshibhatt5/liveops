package com.liveops.modules.organizations;

import com.liveops.domain.User;
import com.liveops.modules.audit.AuditService;
import com.liveops.repository.UserRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.ConflictException;
import com.liveops.service.NotFoundException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class TeamService {

    public record CreateTeamRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description
    ) {}

    public record AddTeamMemberRequest(
            @NotNull UUID userId,
            @Size(max = 32) String teamRole
    ) {}

    public record TeamView(
            UUID id,
            String name,
            String description,
            long memberCount,
            Instant createdAt
    ) {}

    public record TeamMemberView(
            UUID id,
            UUID userId,
            String fullName,
            String email,
            String teamRole,
            Instant createdAt
    ) {}

    private final TeamRepository teamRepository;
    private final TeamMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public TeamService(
            TeamRepository teamRepository,
            TeamMemberRepository memberRepository,
            UserRepository userRepository,
            AuditService auditService
    ) {
        this.teamRepository = teamRepository;
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional
    public TeamView createTeam(LiveOpsPrincipal actor, CreateTeamRequest request) {
        String cleanName = request.name().trim();
        if (teamRepository.existsByTenantIdAndNameIgnoreCase(actor.tenantId(), cleanName)) {
            throw new ConflictException("Team with this name already exists");
        }
        Team team = new Team(
                UUID.randomUUID(),
                actor.tenantId(),
                cleanName,
                request.description() != null ? request.description().trim() : null,
                Instant.now()
        );
        teamRepository.save(team);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "TEAM_CREATED",
                "TEAM",
                team.getId().toString(),
                "Created team '" + cleanName + "'"
        );
        return toView(team);
    }

    @Transactional(readOnly = true)
    public List<TeamView> listTeams(UUID tenantId) {
        return teamRepository.findByTenantIdOrderByNameAsc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public TeamMemberView addMember(LiveOpsPrincipal actor, UUID teamId, AddTeamMemberRequest request) {
        Team team = teamRepository.findByIdAndTenantId(teamId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Team not found"));
        User user = userRepository.findByIdAndTenantId(request.userId(), actor.tenantId())
                .orElseThrow(() -> new NotFoundException("User not found in organization"));
        if (memberRepository.existsByTeamIdAndUserId(team.getId(), user.getId())) {
            throw new ConflictException("User is already a member of this team");
        }

        String role = (request.teamRole() != null && !request.teamRole().isBlank())
                ? request.teamRole().trim().toUpperCase(Locale.ROOT)
                : "MEMBER";
        if (!role.equals("LEAD") && !role.equals("MEMBER")) {
            throw new BadRequestException("teamRole must be LEAD or MEMBER");
        }

        TeamMember member = new TeamMember(
                UUID.randomUUID(),
                actor.tenantId(),
                team.getId(),
                user.getId(),
                role,
                Instant.now()
        );
        memberRepository.save(member);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "TEAM_MEMBER_ADDED",
                "TEAM",
                team.getId().toString(),
                "Added " + user.getEmail() + " as " + role
        );
        return new TeamMemberView(
                member.getId(),
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                member.getTeamRole(),
                member.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<TeamMemberView> listMembers(UUID tenantId, UUID teamId) {
        teamRepository.findByIdAndTenantId(teamId, tenantId)
                .orElseThrow(() -> new NotFoundException("Team not found"));
        return memberRepository.findByTeamIdAndTenantIdOrderByCreatedAtAsc(teamId, tenantId)
                .stream()
                .map(m -> {
                    User u = userRepository.findById(m.getUserId()).orElse(null);
                    return new TeamMemberView(
                            m.getId(),
                            m.getUserId(),
                            u != null ? u.getFullName() : "Unknown",
                            u != null ? u.getEmail() : "",
                            m.getTeamRole(),
                            m.getCreatedAt()
                    );
                })
                .toList();
    }

    @Transactional
    public void removeMember(LiveOpsPrincipal actor, UUID teamId, UUID userId) {
        TeamMember member = memberRepository.findByTeamIdAndUserIdAndTenantId(teamId, userId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Team membership not found"));
        memberRepository.delete(member);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "TEAM_MEMBER_REMOVED",
                "TEAM",
                teamId.toString(),
                "Removed user " + userId
        );
    }

    private TeamView toView(Team team) {
        return new TeamView(
                team.getId(),
                team.getName(),
                team.getDescription(),
                memberRepository.countByTeamIdAndTenantId(team.getId(), team.getTenantId()),
                team.getCreatedAt()
        );
    }
}
