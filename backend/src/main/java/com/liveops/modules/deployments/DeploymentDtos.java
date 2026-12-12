package com.liveops.modules.deployments;

import com.liveops.modules.experiments.RegressionDtos.MetricSnapshotView;
import com.liveops.web.dto.OperationsDtos.GitHubActivityView;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DeploymentDtos {

    private DeploymentDtos() {
    }

    public record GitHubConnectionRequest(
            UUID serviceId,
            @NotBlank @Size(max = 160) String repoFullName,
            @NotNull GitHubAuthMode authMode,
            @Size(max = 120) String oauthClientId,
            @Size(max = 80) String installationId,
            @Size(max = 500) String accessToken,
            @Size(max = 160) String webhookSecret,
            @Size(max = 300) String grantedScopes,
            @Size(max = 80) String defaultBranch
    ) {}

    public record GitHubOAuthExchangeRequest(
            UUID serviceId,
            @NotBlank @Size(max = 160) String repoFullName,
            @NotBlank @Size(max = 200) String code,
            @Size(max = 500) String redirectUri,
            @Size(max = 160) String webhookSecret,
            @Size(max = 80) String defaultBranch
    ) {}

    public record GitHubConnectionView(
            UUID id,
            UUID serviceId,
            String serviceName,
            String repoFullName,
            GitHubAuthMode authMode,
            String oauthClientId,
            String installationId,
            boolean hasAccessToken,
            String tokenHint,
            boolean hasWebhookSecret,
            List<String> grantedScopes,
            GitHubPermissionStatus permissionStatus,
            String defaultBranch,
            Instant lastVerifiedAt,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record GitHubOAuthAuthorizeView(
            boolean oauthConfigured,
            String appSlug,
            String authorizeUrl,
            String setupInstructions
    ) {}

    public record GitHubWebhookDeliveryView(
            UUID id,
            UUID serviceId,
            String deliveryId,
            String eventType,
            String repoFullName,
            boolean signatureValid,
            String payloadSummary,
            Instant receivedAt
    ) {}

    public record DeploymentPolicyRequest(
            @NotBlank @Size(max = 120) String name,
            UUID serviceId,
            @DecimalMin("5.0") @DecimalMax("95.0") double warnRiskThreshold,
            @DecimalMin("10.0") @DecimalMax("100.0") double blockRiskThreshold,
            boolean requireRegressionExecution,
            boolean blockOnFailedExperiment,
            boolean warnOnMissingHistory,
            boolean warnOnIncompleteGithubPerms,
            boolean autoExecuteVerifiedScenarios,
            @Min(1) @Max(10) int maxExperimentsPerRelease,
            boolean enabled
    ) {}

    public record DeploymentPolicyView(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String serviceName,
            String name,
            double warnRiskThreshold,
            double blockRiskThreshold,
            boolean requireRegressionExecution,
            boolean blockOnFailedExperiment,
            boolean warnOnMissingHistory,
            boolean warnOnIncompleteGithubPerms,
            boolean autoExecuteVerifiedScenarios,
            int maxExperimentsPerRelease,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record ConfigChangeFinding(
            String filePath,
            String category,
            String riskSignal,
            String detail
    ) {}

    public record MatchedIncidentEvidence(
            UUID incidentId,
            String serviceName,
            String title,
            String severity,
            String status,
            double similarityScore,
            String rationale,
            String resolutionNote
    ) {}

    public record ExecutedExperimentSummary(
            UUID scenarioId,
            String scenarioTitle,
            UUID executionId,
            String failureType,
            String executionStatus,
            String outcome,
            boolean failureReproduced,
            boolean cleanupVerified,
            boolean recoveryVerified,
            String summary,
            MetricSnapshotView beforeMetrics,
            MetricSnapshotView duringMetrics,
            MetricSnapshotView afterMetrics
    ) {}

    public record EvaluateDeploymentRequest(
            UUID serviceId,
            @Size(max = 160) String repoFullName,
            Integer prNumber,
            @Size(max = 120) String commitSha,
            @Size(max = 120) String releaseTag,
            @Size(max = 32) String eventSource,
            @Size(max = 40) String targetEnvironment,
            List<String> changedFiles,
            @Size(max = 500) String executionTargetBaseUrl
    ) {}

    public record DeploymentAssessmentView(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String serviceName,
            UUID githubConnectionId,
            UUID policyId,
            String eventSource,
            String repoFullName,
            Integer prNumber,
            String commitSha,
            String releaseTag,
            String targetEnvironment,
            List<String> changedFiles,
            List<String> changedComponents,
            List<ConfigChangeFinding> configChanges,
            List<MatchedIncidentEvidence> matchedIncidents,
            List<UUID> selectedScenarioIds,
            List<ExecutedExperimentSummary> experimentResults,
            List<String> measuredMetrics,
            boolean experimentsActuallyExecuted,
            double riskScore,
            Double mlRiskScore,
            DeploymentDecision decision,
            List<String> riskFactors,
            DeploymentPolicyView policyApplied,
            String evidenceExplanation,
            boolean missingHistoricalData,
            boolean githubPermissionsComplete,
            Instant createdAt
    ) {}

    public record DeploymentSummaryView(
            long totalAssessments,
            long passCount,
            long warningCount,
            long blockCount,
            long experimentTestedCount,
            long githubConnectionsCount
    ) {}

    public record GitHubWebhookIngestResult(
            boolean duplicateDelivery,
            String deliveryId,
            String eventType,
            List<GitHubActivityView> activities,
            DeploymentAssessmentView assessment
    ) {}
}
