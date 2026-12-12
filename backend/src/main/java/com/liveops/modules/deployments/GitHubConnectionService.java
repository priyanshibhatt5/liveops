package com.liveops.modules.deployments;

import com.liveops.domain.MonitoredService;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.deployments.DeploymentDtos.*;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Service
public class GitHubConnectionService {

    private final GitHubConnectionRepository connectionRepository;
    private final GitHubWebhookDeliveryRepository deliveryRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final GitHubProperties properties;
    private final GitHubApiClient githubApiClient;
    private final TokenCipher tokenCipher;
    private final AuditService auditService;

    public GitHubConnectionService(
            GitHubConnectionRepository connectionRepository,
            GitHubWebhookDeliveryRepository deliveryRepository,
            MonitoredServiceRepository serviceRepository,
            GitHubProperties properties,
            GitHubApiClient githubApiClient,
            TokenCipher tokenCipher,
            AuditService auditService
    ) {
        this.connectionRepository = connectionRepository;
        this.deliveryRepository = deliveryRepository;
        this.serviceRepository = serviceRepository;
        this.properties = properties;
        this.githubApiClient = githubApiClient;
        this.tokenCipher = tokenCipher;
        this.auditService = auditService;
    }

    public GitHubOAuthAuthorizeView getOAuthConfig() {
        boolean configured = properties.oauthClientId() != null && !properties.oauthClientId().isBlank()
                && properties.oauthClientSecret() != null && !properties.oauthClientSecret().isBlank();
        String url = null;
        if (configured) {
            url = properties.effectiveOauthAuthorizeUrl()
                    + "?client_id=" + URLEncoder.encode(properties.oauthClientId(), StandardCharsets.UTF_8)
                    + "&scope=" + URLEncoder.encode("repo read:org", StandardCharsets.UTF_8);
        }
        String instructions = configured
                ? "Authorize via GitHub OAuth or paste a scoped GitHub App installation token. Required read scopes: repo (or contents:read + pull_requests:read)."
                : "Set LIVEOPS_GITHUB_CLIENT_ID and LIVEOPS_GITHUB_CLIENT_SECRET to enable one-click GitHub OAuth, or connect directly using a scoped GitHub App / Personal Access Token + webhook secret.";
        return new GitHubOAuthAuthorizeView(
                configured,
                properties.appSlug() != null ? properties.appSlug() : "liveops-release-gate",
                url,
                instructions
        );
    }

    @Transactional
    public GitHubConnectionView upsertConnection(LiveOpsPrincipal principal, GitHubConnectionRequest req) {
        UUID tenantId = principal.tenantId();
        String repo = req.repoFullName().trim();
        MonitoredService service = null;
        if (req.serviceId() != null) {
            service = serviceRepository.findByIdAndTenantId(req.serviceId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        }

        String rawToken = req.accessToken() != null && !req.accessToken().isBlank() ? req.accessToken().trim() : null;
        String encryptedToken = rawToken != null ? tokenCipher.encrypt(rawToken) : null;
        String tokenHint = TokenCipher.maskHint(rawToken);
        List<String> scopes = GitHubApiClient.parseScopes(req.grantedScopes());

        Optional<GitHubConnection> existingOpt = connectionRepository.findByTenantIdAndRepoFullNameIgnoreCase(tenantId, repo);
        Instant now = Instant.now();

        GitHubPermissionStatus permStatus;
        if (rawToken == null && existingOpt.isEmpty()) {
            permStatus = GitHubPermissionStatus.TOKEN_MISSING;
        } else if (rawToken != null) {
            permStatus = determineInitialPermissionStatus(req.authMode(), rawToken, scopes);
        } else {
            GitHubConnection existing = existingOpt.get();
            permStatus = existing.getPermissionStatus();
            if (scopes.isEmpty()) {
                scopes = GitHubApiClient.parseScopes(existing.getGrantedScopes());
            }
        }

        GitHubConnection saved;
        if (existingOpt.isPresent()) {
            GitHubConnection existing = existingOpt.get();
            existing.updateConnection(
                    service != null ? service.getId() : existing.getServiceId(),
                    req.authMode(),
                    req.oauthClientId(),
                    req.installationId(),
                    encryptedToken,
                    tokenHint,
                    req.webhookSecret(),
                    String.join(",", scopes),
                    permStatus,
                    req.defaultBranch(),
                    now
            );
            saved = connectionRepository.save(existing);
        } else {
            saved = connectionRepository.save(new GitHubConnection(
                    UUID.randomUUID(),
                    tenantId,
                    service != null ? service.getId() : null,
                    repo,
                    req.authMode(),
                    req.oauthClientId(),
                    req.installationId(),
                    encryptedToken,
                    tokenHint,
                    req.webhookSecret(),
                    String.join(",", scopes),
                    permStatus,
                    req.defaultBranch(),
                    principal.userId(),
                    now
            ));
        }

        if (service != null) {
            service.setGithubRepo(repo);
            if (req.webhookSecret() != null && !req.webhookSecret().isBlank()) {
                service.setGithubWebhookSecret(req.webhookSecret().trim());
            }
            serviceRepository.save(service);
        }

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "GITHUB_CONNECTION_SAVED",
                "GITHUB_CONNECTION",
                saved.getId().toString(),
                "repo=" + repo + ", mode=" + req.authMode() + ", status=" + saved.getPermissionStatus()
        );
        return toView(saved, service != null ? service.getName() : null);
    }

    @Transactional
    public GitHubConnectionView exchangeOAuthCode(LiveOpsPrincipal principal, GitHubOAuthExchangeRequest req) {
        UUID tenantId = principal.tenantId();
        var tokenResult = githubApiClient.exchangeOAuthCode(req.code(), req.redirectUri());
        var verification = githubApiClient.verifyRepositoryAccess(req.repoFullName().trim(), tokenResult.accessToken());
        List<String> effectiveScopes = !verification.scopes().isEmpty() ? verification.scopes() : tokenResult.scopes();

        GitHubConnectionView view = upsertConnection(principal, new GitHubConnectionRequest(
                req.serviceId(),
                req.repoFullName().trim(),
                GitHubAuthMode.OAUTH_APP,
                properties.oauthClientId(),
                null,
                tokenResult.accessToken(),
                req.webhookSecret(),
                String.join(",", effectiveScopes),
                req.defaultBranch()
        ));

        connectionRepository.findByIdAndTenantId(view.id(), tenantId).ifPresent(conn -> {
            conn.markVerified(verification.status(), String.join(",", effectiveScopes), Instant.now());
            connectionRepository.save(conn);
        });
        return getConnection(tenantId, view.id());
    }

    @Transactional
    public GitHubConnectionView verifyConnection(LiveOpsPrincipal principal, UUID connectionId) {
        UUID tenantId = principal.tenantId();
        GitHubConnection conn = connectionRepository.findByIdAndTenantId(connectionId, tenantId)
                .orElseThrow(() -> new NotFoundException("GitHub connection not found"));

        String rawToken = decryptToken(conn);
        var result = githubApiClient.verifyRepositoryAccess(conn.getRepoFullName(), rawToken);
        List<String> scopes = !result.scopes().isEmpty()
                ? result.scopes()
                : GitHubApiClient.parseScopes(conn.getGrantedScopes());

        conn.markVerified(result.status(), String.join(",", scopes), Instant.now());
        GitHubConnection saved = connectionRepository.save(conn);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "GITHUB_CONNECTION_VERIFIED",
                "GITHUB_CONNECTION",
                saved.getId().toString(),
                "status=" + saved.getPermissionStatus() + ", detail=" + result.detail()
        );
        return toView(saved, resolveServiceName(tenantId, saved.getServiceId()));
    }

    @Transactional(readOnly = true)
    public List<GitHubConnectionView> listConnections(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> names.put(s.getId(), s.getName()));
        return connectionRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId).stream()
                .map(c -> toView(c, c.getServiceId() != null ? names.get(c.getServiceId()) : null))
                .toList();
    }

    @Transactional(readOnly = true)
    public GitHubConnectionView getConnection(UUID tenantId, UUID connectionId) {
        GitHubConnection conn = connectionRepository.findByIdAndTenantId(connectionId, tenantId)
                .orElseThrow(() -> new NotFoundException("GitHub connection not found"));
        return toView(conn, resolveServiceName(tenantId, conn.getServiceId()));
    }

    @Transactional(readOnly = true)
    public List<GitHubWebhookDeliveryView> listDeliveries(UUID tenantId, int limit) {
        return deliveryRepository.findByTenantIdOrderByReceivedAtDesc(
                        tenantId, PageRequest.of(0, Math.max(1, Math.min(100, limit))))
                .stream()
                .map(d -> new GitHubWebhookDeliveryView(
                        d.getId(), d.getServiceId(), d.getDeliveryId(), d.getEventType(),
                        d.getRepoFullName(), d.isSignatureValid(), d.getPayloadSummary(), d.getReceivedAt()))
                .toList();
    }

    public String decryptToken(GitHubConnection connection) {
        if (connection == null || connection.getAccessTokenEncrypted() == null) {
            return null;
        }
        return tokenCipher.decrypt(connection.getAccessTokenEncrypted());
    }

    private GitHubPermissionStatus determineInitialPermissionStatus(
            GitHubAuthMode authMode,
            String rawToken,
            List<String> scopes
    ) {
        if (rawToken == null || rawToken.isBlank()) {
            return GitHubPermissionStatus.TOKEN_MISSING;
        }
        if (!scopes.isEmpty() && !GitHubApiClient.hasSufficientReadScopes(scopes)) {
            return GitHubPermissionStatus.INCOMPLETE_PERMISSIONS;
        }
        return authMode == GitHubAuthMode.WEBHOOK_ONLY && scopes.isEmpty()
                ? GitHubPermissionStatus.TOKEN_MISSING
                : GitHubPermissionStatus.CONNECTED;
    }

    private String resolveServiceName(UUID tenantId, UUID serviceId) {
        if (serviceId == null) return null;
        return serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .map(MonitoredService::getName)
                .orElse(null);
    }

    private GitHubConnectionView toView(GitHubConnection c, String serviceName) {
        return new GitHubConnectionView(
                c.getId(),
                c.getServiceId(),
                serviceName,
                c.getRepoFullName(),
                c.getAuthMode(),
                c.getOauthClientId(),
                c.getInstallationId(),
                c.getAccessTokenEncrypted() != null && !c.getAccessTokenEncrypted().isBlank(),
                c.getTokenHint(),
                c.getWebhookSecret() != null && !c.getWebhookSecret().isBlank(),
                GitHubApiClient.parseScopes(c.getGrantedScopes()),
                c.getPermissionStatus(),
                c.getDefaultBranch(),
                c.getLastVerifiedAt(),
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }
}
