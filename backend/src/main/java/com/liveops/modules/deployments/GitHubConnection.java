package com.liveops.modules.deployments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "github_connections")
public class GitHubConnection {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(name = "repo_full_name", nullable = false, length = 160)
    private String repoFullName;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_mode", nullable = false, length = 32)
    private GitHubAuthMode authMode;

    @Column(name = "oauth_client_id", length = 120)
    private String oauthClientId;

    @Column(name = "installation_id", length = 80)
    private String installationId;

    @Column(name = "access_token_encrypted", columnDefinition = "TEXT")
    private String accessTokenEncrypted;

    @Column(name = "token_hint", length = 32)
    private String tokenHint;

    @Column(name = "webhook_secret", length = 160)
    private String webhookSecret;

    @Column(name = "granted_scopes", nullable = false, length = 300)
    private String grantedScopes;

    @Enumerated(EnumType.STRING)
    @Column(name = "permission_status", nullable = false, length = 32)
    private GitHubPermissionStatus permissionStatus;

    @Column(name = "default_branch", nullable = false, length = 80)
    private String defaultBranch;

    @Column(name = "last_verified_at")
    private Instant lastVerifiedAt;

    @Column(name = "created_by_id")
    private UUID createdById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected GitHubConnection() {
    }

    public GitHubConnection(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String repoFullName,
            GitHubAuthMode authMode,
            String oauthClientId,
            String installationId,
            String accessTokenEncrypted,
            String tokenHint,
            String webhookSecret,
            String grantedScopes,
            GitHubPermissionStatus permissionStatus,
            String defaultBranch,
            UUID createdById,
            Instant now
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.repoFullName = repoFullName;
        this.authMode = authMode;
        this.oauthClientId = oauthClientId;
        this.installationId = installationId;
        this.accessTokenEncrypted = accessTokenEncrypted;
        this.tokenHint = tokenHint;
        this.webhookSecret = webhookSecret;
        this.grantedScopes = grantedScopes != null ? grantedScopes : "";
        this.permissionStatus = permissionStatus;
        this.defaultBranch = defaultBranch != null && !defaultBranch.isBlank() ? defaultBranch : "main";
        this.createdById = createdById;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getRepoFullName() { return repoFullName; }
    public GitHubAuthMode getAuthMode() { return authMode; }
    public String getOauthClientId() { return oauthClientId; }
    public String getInstallationId() { return installationId; }
    public String getAccessTokenEncrypted() { return accessTokenEncrypted; }
    public String getTokenHint() { return tokenHint; }
    public String getWebhookSecret() { return webhookSecret; }
    public String getGrantedScopes() { return grantedScopes; }
    public GitHubPermissionStatus getPermissionStatus() { return permissionStatus; }
    public String getDefaultBranch() { return defaultBranch; }
    public Instant getLastVerifiedAt() { return lastVerifiedAt; }
    public UUID getCreatedById() { return createdById; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void updateConnection(
            UUID serviceId,
            GitHubAuthMode authMode,
            String oauthClientId,
            String installationId,
            String accessTokenEncrypted,
            String tokenHint,
            String webhookSecret,
            String grantedScopes,
            GitHubPermissionStatus permissionStatus,
            String defaultBranch,
            Instant now
    ) {
        this.serviceId = serviceId;
        this.authMode = authMode;
        if (oauthClientId != null) this.oauthClientId = oauthClientId;
        if (installationId != null) this.installationId = installationId;
        if (accessTokenEncrypted != null) {
            this.accessTokenEncrypted = accessTokenEncrypted;
            this.tokenHint = tokenHint;
        }
        if (webhookSecret != null && !webhookSecret.isBlank()) {
            this.webhookSecret = webhookSecret;
        }
        if (grantedScopes != null) this.grantedScopes = grantedScopes;
        this.permissionStatus = permissionStatus;
        if (defaultBranch != null && !defaultBranch.isBlank()) {
            this.defaultBranch = defaultBranch;
        }
        this.updatedAt = now;
    }

    public void markVerified(GitHubPermissionStatus status, String grantedScopes, Instant now) {
        this.permissionStatus = status;
        if (grantedScopes != null) {
            this.grantedScopes = grantedScopes;
        }
        this.lastVerifiedAt = now;
        this.updatedAt = now;
    }
}
