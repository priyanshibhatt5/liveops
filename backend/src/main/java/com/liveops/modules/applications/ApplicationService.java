package com.liveops.modules.applications;

import com.liveops.modules.audit.AuditService;
import com.liveops.modules.organizations.Team;
import com.liveops.modules.organizations.TeamRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.NotFoundException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class ApplicationService {

    public record CreateApplicationRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 40) String environment,
            @Size(max = 500) String repoUrl,
            UUID ownerTeamId
    ) {}

    public record ApplicationView(
            UUID id,
            String name,
            String slug,
            String environment,
            String repoUrl,
            UUID ownerTeamId,
            String ownerTeamName,
            Instant createdAt
    ) {}

    private final ApplicationRepository applicationRepository;
    private final TeamRepository teamRepository;
    private final AuditService auditService;

    public ApplicationService(
            ApplicationRepository applicationRepository,
            TeamRepository teamRepository,
            AuditService auditService
    ) {
        this.applicationRepository = applicationRepository;
        this.teamRepository = teamRepository;
        this.auditService = auditService;
    }

    @Transactional
    public ApplicationView create(LiveOpsPrincipal actor, CreateApplicationRequest request) {
        if (request.ownerTeamId() != null) {
            teamRepository.findByIdAndTenantId(request.ownerTeamId(), actor.tenantId())
                    .orElseThrow(() -> new NotFoundException("Owner team not found in organization"));
        }

        String baseSlug = toSlug(request.name());
        String slug = baseSlug;
        int suffix = 1;
        while (applicationRepository.existsByTenantIdAndSlug(actor.tenantId(), slug)) {
            slug = baseSlug + "-" + (++suffix);
        }

        String env = (request.environment() != null && !request.environment().isBlank())
                ? request.environment().trim().toLowerCase(Locale.ROOT)
                : "production";

        Application app = new Application(
                UUID.randomUUID(),
                actor.tenantId(),
                request.name().trim(),
                slug,
                env,
                request.repoUrl() != null && !request.repoUrl().isBlank() ? request.repoUrl().trim() : null,
                request.ownerTeamId(),
                Instant.now()
        );
        applicationRepository.save(app);

        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "APPLICATION_CREATED",
                "APPLICATION",
                app.getId().toString(),
                "Registered application '" + app.getName() + "' (" + env + ")"
        );
        return toView(app);
    }

    @Transactional(readOnly = true)
    public List<ApplicationView> list(UUID tenantId) {
        return applicationRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public ApplicationView get(UUID tenantId, UUID appId) {
        Application app = applicationRepository.findByIdAndTenantId(appId, tenantId)
                .orElseThrow(() -> new NotFoundException("Application not found"));
        return toView(app);
    }

    private ApplicationView toView(Application app) {
        String teamName = app.getOwnerTeamId() == null ? null :
                teamRepository.findById(app.getOwnerTeamId()).map(Team::getName).orElse(null);
        return new ApplicationView(
                app.getId(),
                app.getName(),
                app.getSlug(),
                app.getEnvironment(),
                app.getRepoUrl(),
                app.getOwnerTeamId(),
                teamName,
                app.getCreatedAt()
        );
    }

    private String toSlug(String name) {
        String cleaned = name.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return cleaned.isEmpty() ? "app" : cleaned;
    }
}
