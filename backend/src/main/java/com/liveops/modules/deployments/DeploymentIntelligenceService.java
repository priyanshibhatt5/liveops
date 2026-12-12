package com.liveops.modules.deployments;

import com.liveops.domain.*;
import com.liveops.modules.anomaly.AnomalyDetection;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.applications.Application;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.deployments.DeploymentDtos.*;
import com.liveops.modules.experiments.*;
import com.liveops.modules.experiments.RegressionDtos.ExecuteScenarioRequest;
import com.liveops.modules.experiments.RegressionDtos.ExperimentExecutionView;
import com.liveops.modules.intelligence.MlClientService;
import com.liveops.modules.intelligence.MlClientService.*;
import com.liveops.modules.shared.CorrelationIdFilter;
import com.liveops.repository.IncidentEventRepository;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.GitHubIntegrationService;
import com.liveops.service.NotFoundException;
import com.liveops.web.dto.OperationsDtos.GitHubActivityView;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class DeploymentIntelligenceService {

    private final DeploymentAssessmentRepository assessmentRepository;
    private final GitHubConnectionRepository connectionRepository;
    private final GitHubWebhookDeliveryRepository deliveryRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final ApplicationRepository applicationRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository incidentEventRepository;
    private final AnomalyDetectionRepository anomalyRepository;
    private final FailureScenarioRepository scenarioRepository;
    private final RegressionScenarioService regressionService;
    private final ChangeImpactAnalyzer changeImpactAnalyzer;
    private final DeploymentPolicyService policyService;
    private final GitHubConnectionService connectionService;
    private final GitHubApiClient githubApiClient;
    private final GitHubIntegrationService githubIntegrationService;
    private final MlClientService mlClientService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    public DeploymentIntelligenceService(
            DeploymentAssessmentRepository assessmentRepository,
            GitHubConnectionRepository connectionRepository,
            GitHubWebhookDeliveryRepository deliveryRepository,
            MonitoredServiceRepository serviceRepository,
            ApplicationRepository applicationRepository,
            IncidentRepository incidentRepository,
            IncidentEventRepository incidentEventRepository,
            AnomalyDetectionRepository anomalyRepository,
            FailureScenarioRepository scenarioRepository,
            RegressionScenarioService regressionService,
            ChangeImpactAnalyzer changeImpactAnalyzer,
            DeploymentPolicyService policyService,
            GitHubConnectionService connectionService,
            GitHubApiClient githubApiClient,
            GitHubIntegrationService githubIntegrationService,
            MlClientService mlClientService,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager txManager
    ) {
        this.assessmentRepository = assessmentRepository;
        this.connectionRepository = connectionRepository;
        this.deliveryRepository = deliveryRepository;
        this.serviceRepository = serviceRepository;
        this.applicationRepository = applicationRepository;
        this.incidentRepository = incidentRepository;
        this.incidentEventRepository = incidentEventRepository;
        this.anomalyRepository = anomalyRepository;
        this.scenarioRepository = scenarioRepository;
        this.regressionService = regressionService;
        this.changeImpactAnalyzer = changeImpactAnalyzer;
        this.policyService = policyService;
        this.connectionService = connectionService;
        this.githubApiClient = githubApiClient;
        this.githubIntegrationService = githubIntegrationService;
        this.mlClientService = mlClientService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    public GitHubWebhookIngestResult ingestWebhookAndAssess(
            String serviceKey,
            String eventType,
            String deliveryHeader,
            String signatureHeader,
            String rawPayload
    ) {
        MonitoredService service = serviceRepository.findByServiceKey(serviceKey)
                .orElseThrow(() -> new NotFoundException("Unknown service webhook key"));
        UUID tenantId = service.getTenantId();

        GitHubConnection connection = connectionRepository
                .findFirstByTenantIdAndServiceIdOrderByUpdatedAtDesc(tenantId, service.getId())
                .orElse(null);

        String effectiveSecret = (connection != null && connection.getWebhookSecret() != null && !connection.getWebhookSecret().isBlank())
                ? connection.getWebhookSecret()
                : service.getGithubWebhookSecret();

        if (effectiveSecret == null || effectiveSecret.isBlank()) {
            auditService.record(
                    tenantId,
                    null,
                    "github-webhook",
                    "GITHUB_WEBHOOK_SECRET_MISSING",
                    "MONITORED_SERVICE",
                    service.getId().toString(),
                    "Rejected GitHub webhook event=" + eventType + " because no webhook secret is configured"
            );
            throw new AccessDeniedException("GitHub webhook secret must be configured before accepting webhook deliveries");
        }
        try {
            verifyHmacSignature(effectiveSecret, signatureHeader, rawPayload);
        } catch (AccessDeniedException ex) {
            auditService.record(
                    tenantId,
                    null,
                    "github-webhook",
                    "GITHUB_WEBHOOK_SIGNATURE_INVALID",
                    "MONITORED_SERVICE",
                    service.getId().toString(),
                    "Rejected GitHub webhook event=" + eventType + " due to missing/invalid signature"
            );
            throw ex;
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception ex) {
            throw new BadRequestException("Invalid JSON GitHub payload");
        }

        String repoName = root.path("repository").path("full_name")
                .asString(connection != null ? connection.getRepoFullName()
                        : (service.getGithubRepo() != null ? service.getGithubRepo() : service.getName()));

        if (connection == null) {
            connection = connectionRepository.findByTenantIdAndRepoFullNameIgnoreCase(tenantId, repoName).orElse(null);
        }

        String normalizedEvent = eventType != null && !eventType.isBlank()
                ? eventType.trim().toLowerCase(Locale.ROOT)
                : "push";
        String deliveryId = (deliveryHeader != null && !deliveryHeader.isBlank())
                ? deliveryHeader.trim()
                : "sha256:" + sha256Hex(normalizedEvent + ":" + rawPayload);

        if (deliveryRepository.findByTenantIdAndDeliveryId(tenantId, deliveryId).isPresent()) {
            return new GitHubWebhookIngestResult(true, deliveryId, normalizedEvent, List.of(), null);
        }

        try {
            deliveryRepository.save(new GitHubWebhookDelivery(
                    UUID.randomUUID(),
                    tenantId,
                    service.getId(),
                    deliveryId,
                    normalizedEvent.toUpperCase(Locale.ROOT),
                    repoName,
                    true,
                    summarizeWebhook(normalizedEvent, root),
                    Instant.now()
            ));
        } catch (DataIntegrityViolationException duplicateEx) {
            return new GitHubWebhookIngestResult(true, deliveryId, normalizedEvent, List.of(), null);
        }

        // Preserve activity log history
        List<GitHubActivityView> activities = githubIntegrationService.ingestWebhook(
                serviceKey, normalizedEvent, signatureHeader, rawPayload);

        // Extract deployment evaluation parameters from payload
        ParsedWebhookPayload parsed = parseWebhookPayload(normalizedEvent, root);

        LiveOpsPrincipal webhookActor = new LiveOpsPrincipal(
                null,
                tenantId,
                "github-webhook@" + repoName,
                "GitHub Webhook (" + repoName + ")",
                Role.ENGINEER
        );

        EvaluateDeploymentRequest evalReq = new EvaluateDeploymentRequest(
                service.getId(),
                repoName,
                parsed.prNumber(),
                parsed.commitSha(),
                parsed.releaseTag(),
                parsed.eventSource(),
                parsed.targetEnvironment(),
                parsed.changedFiles(),
                null
        );

        DeploymentAssessmentView assessment = evaluateDeploymentInternal(webhookActor, evalReq, parsed.contextText(), connection);
        return new GitHubWebhookIngestResult(false, deliveryId, normalizedEvent, activities, assessment);
    }

    public DeploymentAssessmentView evaluateDeployment(
            LiveOpsPrincipal principal,
            EvaluateDeploymentRequest request
    ) {
        return evaluateDeploymentInternal(principal, request, buildContextText(request), null);
    }

    private DeploymentAssessmentView evaluateDeploymentInternal(
            LiveOpsPrincipal principal,
            EvaluateDeploymentRequest request,
            String contextText,
            GitHubConnection preloadedConnection
    ) {
        UUID tenantId = principal.tenantId();
        List<MonitoredService> tenantServices = serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);

        MonitoredService primaryService = null;
        if (request.serviceId() != null) {
            primaryService = serviceRepository.findByIdAndTenantId(request.serviceId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Target monitored service not found"));
        }

        GitHubConnection connection = preloadedConnection;
        if (connection == null && request.repoFullName() != null && !request.repoFullName().isBlank()) {
            connection = connectionRepository.findByTenantIdAndRepoFullNameIgnoreCase(tenantId, request.repoFullName().trim())
                    .orElse(null);
        }
        if (connection == null && primaryService != null) {
            connection = connectionRepository
                    .findFirstByTenantIdAndServiceIdOrderByUpdatedAtDesc(tenantId, primaryService.getId())
                    .orElse(null);
            if (connection == null && primaryService.getGithubRepo() != null) {
                connection = connectionRepository
                        .findByTenantIdAndRepoFullNameIgnoreCase(tenantId, primaryService.getGithubRepo())
                        .orElse(null);
            }
        }

        if (primaryService == null && connection != null && connection.getServiceId() != null) {
            primaryService = serviceRepository.findByIdAndTenantId(connection.getServiceId(), tenantId).orElse(null);
        }

        // Gather changed files from request AND GitHub API if connected
        LinkedHashSet<String> mergedFiles = new LinkedHashSet<>();
        if (request.changedFiles() != null) {
            request.changedFiles().stream()
                    .filter(f -> f != null && !f.isBlank())
                    .map(String::trim)
                    .forEach(mergedFiles::add);
        }

        boolean githubPermissionsComplete = true;
        List<String> githubPermissionNotes = new ArrayList<>();

        if (connection != null) {
            if (connection.getPermissionStatus() != GitHubPermissionStatus.CONNECTED) {
                githubPermissionsComplete = false;
                githubPermissionNotes.add("GitHub repository connection '" + connection.getRepoFullName()
                        + "' has permission status " + connection.getPermissionStatus());
            }
            String token = connectionService.decryptToken(connection);
            if (request.prNumber() != null && request.prNumber() > 0) {
                var prFetch = githubApiClient.fetchPullRequestFiles(connection.getRepoFullName(), request.prNumber(), token);
                mergedFiles.addAll(prFetch.files());
                if (!prFetch.permissionComplete()) {
                    githubPermissionsComplete = false;
                    githubPermissionNotes.add(prFetch.note());
                }
            } else if (request.commitSha() != null && !request.commitSha().isBlank() && mergedFiles.isEmpty()) {
                var commitFetch = githubApiClient.fetchCommitFiles(connection.getRepoFullName(), request.commitSha().trim(), token);
                mergedFiles.addAll(commitFetch.files());
                if (!commitFetch.permissionComplete()) {
                    githubPermissionsComplete = false;
                    githubPermissionNotes.add(commitFetch.note());
                }
            }
        }

        // Analyze changed files, impacted services, and configuration changes
        var impact = changeImpactAnalyzer.analyze(
                tenantId,
                primaryService,
                tenantServices,
                new ArrayList<>(mergedFiles),
                contextText
        );

        if (primaryService == null && !impact.impactedServiceIds().isEmpty()) {
            UUID inferredId = impact.impactedServiceIds().get(0);
            primaryService = serviceRepository.findByIdAndTenantId(inferredId, tenantId).orElse(null);
        }

        DeploymentPolicyView policy = policyService.resolveEffectivePolicy(
                tenantId,
                primaryService != null ? primaryService.getId() : null
        );

        // Match historical incidents (tenant-isolated)
        List<Incident> tenantIncidents = incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        Map<UUID, String> serviceNames = new HashMap<>();
        tenantServices.forEach(s -> serviceNames.put(s.getId(), s.getName()));

        List<MatchedIncidentEvidence> matchedIncidents = matchHistoricalIncidents(
                tenantId, impact, tenantIncidents, serviceNames);
        boolean missingHistoricalData = tenantIncidents.isEmpty() || matchedIncidents.isEmpty();

        // Active anomalies on impacted services
        int activeAnomalies = 0;
        for (UUID svcId : impact.impactedServiceIds()) {
            activeAnomalies += (int) anomalyRepository
                    .findByTenantIdAndServiceIdOrderByDetectedAtDesc(tenantId, svcId, PageRequest.of(0, 5))
                    .stream().filter(AnomalyDetection::isAnomaly).count();
        }

        // Select failure scenarios for impacted services & matched domains
        List<FailureScenario> selectedScenarios = selectRelevantScenarios(
                tenantId, impact, matchedIncidents, policy.maxExperimentsPerRelease());
        List<UUID> selectedScenarioIds = selectedScenarios.stream().map(FailureScenario::getId).toList();

        // Execute selected scenarios only against an isolated non-production target
        List<ExecutedExperimentSummary> experimentResults = new ArrayList<>();
        List<String> measuredMetrics = new ArrayList<>();
        List<String> skippedExperimentNotes = new ArrayList<>();

        String targetEnv = request.targetEnvironment() != null && !request.targetEnvironment().isBlank()
                ? request.targetEnvironment().trim().toUpperCase(Locale.ROOT)
                : "STAGING";

        if (policy.autoExecuteVerifiedScenarios() && !selectedScenarios.isEmpty()) {
            for (FailureScenario scenario : selectedScenarios) {
                MonitoredService scenarioSvc = serviceRepository
                        .findByIdAndTenantId(scenario.getTargetServiceId(), tenantId)
                        .orElse(null);
                if (scenarioSvc == null) continue;

                String execUrl = resolveIsolatedTargetUrl(tenantId, scenarioSvc, request.executionTargetBaseUrl());
                if (execUrl == null) {
                    skippedExperimentNotes.add("Skipped scenario '" + scenario.getTitle()
                            + "': no isolated staging target URL available (production execution prohibited).");
                    continue;
                }
                if (scenario.getStatus() != ScenarioStatus.APPROVED && scenario.getStatus() != ScenarioStatus.VERIFIED) {
                    skippedExperimentNotes.add("Skipped scenario '" + scenario.getTitle()
                            + "': status is " + scenario.getStatus() + " (requires APPROVED/VERIFIED).");
                    continue;
                }

                try {
                    ExperimentExecutionView started = regressionService.executeScenario(
                            principal,
                            scenario.getId(),
                            new ExecuteScenarioRequest(null, execUrl)
                    );
                    ExperimentExecutionView finished = awaitExecution(tenantId, started.id(), 40_000L);
                    boolean failedRun = finished.outcome() != ExperimentOutcome.PASSED;
                    experimentResults.add(new ExecutedExperimentSummary(
                            scenario.getId(),
                            scenario.getTitle(),
                            finished.id(),
                            finished.failureType().name(),
                            finished.status().name(),
                            finished.outcome() != null ? finished.outcome().name() : finished.status().name(),
                            finished.failureReproduced(),
                            finished.cleanupVerified(),
                            finished.recoveryVerified(),
                            finished.evidenceSummary(),
                            finished.beforeMetrics(),
                            finished.duringMetrics(),
                            finished.afterMetrics()
                    ));
                    if (finished.metricsDelta() != null) {
                        measuredMetrics.add(scenario.getTitle()
                                + ": errDelta=" + finished.metricsDelta().errorRateDeltaPct()
                                + "%, latDelta=" + finished.metricsDelta().latencyDeltaMs()
                                + "ms, postCleanupErr=" + finished.metricsDelta().postCleanupErrorRatePct() + "%");
                    }
                } catch (Exception ex) {
                    skippedExperimentNotes.add("Could not execute scenario '" + scenario.getTitle() + "': " + ex.getMessage());
                }
            }
        }

        boolean experimentsActuallyExecuted = !experimentResults.isEmpty();

        // Optional ML release-risk scoring signal (never sole blocker!)
        Double mlRiskScore = fetchOptionalMlScore(
                tenantId, primaryService, impact, matchedIncidents, activeAnomalies, experimentResults, policy);

        // Deterministic + policy-driven evaluation & evidence synthesis
        RiskAssessmentCalc calc = calculatePolicyDecision(
                impact,
                matchedIncidents,
                activeAnomalies,
                selectedScenarios,
                experimentResults,
                experimentsActuallyExecuted,
                skippedExperimentNotes,
                missingHistoricalData,
                githubPermissionsComplete,
                githubPermissionNotes,
                mlRiskScore,
                policy
        );

        String eventSource = request.eventSource() != null && !request.eventSource().isBlank()
                ? request.eventSource().trim().toUpperCase(Locale.ROOT)
                : (request.prNumber() != null ? "PULL_REQUEST" : (request.releaseTag() != null ? "RELEASE" : "MANUAL"));
        String repoFullName = request.repoFullName() != null && !request.repoFullName().isBlank()
                ? request.repoFullName().trim()
                : (connection != null ? connection.getRepoFullName() : (primaryService != null ? primaryService.getGithubRepo() : null));

        final UUID policyId = policy.id();
        final UUID connectionId = connection != null ? connection.getId() : null;
        final UUID primaryServiceId = primaryService != null ? primaryService.getId() : null;
        final String primaryServiceName = primaryService != null ? primaryService.getName() : "Tenant-wide";
        final boolean finalGithubPermissionsComplete = githubPermissionsComplete;

        DeploymentAssessment saved = txTemplate.execute(status -> {
            DeploymentAssessment entity = new DeploymentAssessment(
                    UUID.randomUUID(),
                    tenantId,
                    primaryServiceId,
                    connectionId,
                    policyId,
                    eventSource,
                    repoFullName,
                    request.prNumber(),
                    request.commitSha(),
                    request.releaseTag(),
                    targetEnv,
                    writeJson(impact.changedFiles()),
                    writeJson(impact.changedComponents()),
                    writeJson(impact.configChanges()),
                    writeJson(matchedIncidents),
                    writeJson(selectedScenarioIds),
                    writeJson(experimentResults),
                    writeJson(measuredMetrics),
                    experimentsActuallyExecuted,
                    calc.finalScore(),
                    mlRiskScore,
                    calc.decision(),
                    writeJson(calc.riskFactors()),
                    writeJson(policy),
                    calc.evidenceExplanation(),
                    missingHistoricalData,
                    finalGithubPermissionsComplete,
                    principal.userId(),
                    Instant.now()
            );
            DeploymentAssessment persisted = assessmentRepository.save(entity);
            auditService.record(
                    tenantId,
                    principal.userId(),
                    principal.email(),
                    "DEPLOYMENT_ASSESSED",
                    "DEPLOYMENT_ASSESSMENT",
                    persisted.getId().toString(),
                    "decision=" + persisted.getDecision()
                            + ", score=" + persisted.getRiskScore()
                            + ", executedExperiments=" + experimentResults.size()
                            + ", actuallyExecuted=" + experimentsActuallyExecuted
            );
            return persisted;
        });

        return toView(saved, primaryServiceName);
    }

    @Transactional(readOnly = true)
    public List<DeploymentAssessmentView> listAssessments(UUID tenantId, UUID serviceId, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        Map<UUID, String> names = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> names.put(s.getId(), s.getName()));

        List<DeploymentAssessment> list = serviceId != null
                ? assessmentRepository.findByTenantIdAndServiceIdOrderByCreatedAtDesc(tenantId, serviceId, PageRequest.of(0, safeLimit))
                : assessmentRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(0, safeLimit));

        return list.stream()
                .map(a -> toView(a, a.getServiceId() != null ? names.getOrDefault(a.getServiceId(), "Service") : "Tenant-wide"))
                .toList();
    }

    @Transactional(readOnly = true)
    public DeploymentAssessmentView getAssessment(UUID tenantId, UUID assessmentId) {
        DeploymentAssessment a = assessmentRepository.findByIdAndTenantId(assessmentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Deployment assessment not found"));
        String svcName = a.getServiceId() != null
                ? serviceRepository.findByIdAndTenantId(a.getServiceId(), tenantId).map(MonitoredService::getName).orElse("Service")
                : "Tenant-wide";
        return toView(a, svcName);
    }

    @Transactional(readOnly = true)
    public DeploymentSummaryView getSummary(UUID tenantId) {
        List<DeploymentAssessment> all = assessmentRepository.findByTenantIdOrderByCreatedAtDesc(
                tenantId, PageRequest.of(0, 500));
        long pass = all.stream().filter(a -> a.getDecision() == DeploymentDecision.PASS).count();
        long warn = all.stream().filter(a -> a.getDecision() == DeploymentDecision.WARNING).count();
        long block = all.stream().filter(a -> a.getDecision() == DeploymentDecision.BLOCK).count();
        long tested = all.stream().filter(DeploymentAssessment::isExperimentsActuallyExecuted).count();
        long conns = connectionRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId).size();
        return new DeploymentSummaryView(all.size(), pass, warn, block, tested, conns);
    }

    private List<MatchedIncidentEvidence> matchHistoricalIncidents(
            UUID tenantId,
            ChangeImpactAnalyzer.ChangeImpactResult impact,
            List<Incident> tenantIncidents,
            Map<UUID, String> serviceNames
    ) {
        List<MatchedIncidentEvidence> matches = new ArrayList<>();
        Set<UUID> impactedServiceIds = new HashSet<>(impact.impactedServiceIds());

        for (Incident inc : tenantIncidents) {
            if (matches.size() >= 10) break;
            double score = 0.0;
            List<String> reasons = new ArrayList<>();

            if (inc.getServiceId() != null && impactedServiceIds.contains(inc.getServiceId())) {
                score += 0.45;
                reasons.add("Same affected service");
            }
            if (inc.getStatus() == IncidentStatus.RESOLVED) {
                score += 0.10;
            }

            String text = ((inc.getTitle() != null ? inc.getTitle() : "") + " "
                    + (inc.getDescription() != null ? inc.getDescription() : "") + " "
                    + (inc.getFingerprint() != null ? inc.getFingerprint() : "")).toLowerCase(Locale.ROOT);
            List<String> sharedTokens = new ArrayList<>();
            for (String token : impact.domainTokens()) {
                if (text.contains(token)) {
                    sharedTokens.add(token);
                }
            }
            if (!sharedTokens.isEmpty()) {
                score += Math.min(0.45, sharedTokens.size() * 0.12);
                reasons.add("Shared tokens: " + String.join(", ", sharedTokens.stream().limit(4).toList()));
            }

            if (score >= 0.35) {
                String resNote = resolveNoteForIncident(tenantId, inc);
                matches.add(new MatchedIncidentEvidence(
                        inc.getId(),
                        inc.getServiceId() != null ? serviceNames.getOrDefault(inc.getServiceId(), "Service") : "Tenant-wide",
                        inc.getTitle(),
                        inc.getSeverity().name(),
                        inc.getStatus().name(),
                        Math.round(Math.min(0.99, score) * 100.0) / 100.0,
                        String.join("; ", reasons),
                        resNote
                ));
            }
        }
        matches.sort((a, b) -> Double.compare(b.similarityScore(), a.similarityScore()));
        return matches;
    }

    private List<FailureScenario> selectRelevantScenarios(
            UUID tenantId,
            ChangeImpactAnalyzer.ChangeImpactResult impact,
            List<MatchedIncidentEvidence> matchedIncidents,
            int maxLimit
    ) {
        List<FailureScenario> allTenantScenarios = scenarioRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        Set<UUID> impactedIds = new HashSet<>(impact.impactedServiceIds());
        Set<UUID> matchedIncIds = new HashSet<>();
        matchedIncidents.forEach(m -> matchedIncIds.add(m.incidentId()));

        List<FailureScenario> eligible = allTenantScenarios.stream()
                .filter(s -> s.getStatus() != ScenarioStatus.ARCHIVED)
                .filter(s -> impactedIds.isEmpty() || impactedIds.contains(s.getTargetServiceId())
                        || (s.getSourceIncidentId() != null && matchedIncIds.contains(s.getSourceIncidentId())))
                .sorted(Comparator
                        .comparingInt((FailureScenario s) -> statusRank(s.getStatus()))
                        .thenComparingInt((FailureScenario s) -> domainMatchRank(s, impact))
                        .thenComparing(FailureScenario::getUpdatedAt, Comparator.reverseOrder()))
                .limit(Math.max(1, maxLimit))
                .toList();
        return eligible;
    }

    private static int statusRank(ScenarioStatus status) {
        return switch (status) {
            case VERIFIED -> 0;
            case APPROVED -> 1;
            case CANDIDATE -> 2;
            case ARCHIVED -> 3;
        };
    }

    private static int domainMatchRank(FailureScenario s, ChangeImpactAnalyzer.ChangeImpactResult impact) {
        String ft = s.getFailureType().name().toLowerCase(Locale.ROOT);
        for (ConfigChangeFinding cf : impact.configChanges()) {
            String cat = cf.category().toLowerCase(Locale.ROOT);
            if ((cat.contains("payment") || cat.contains("timeout") || cat.contains("retry")) && ft.contains("payment")) {
                return 0;
            }
            if ((cat.contains("pool") || cat.contains("database")) && ft.contains("db_pool")) {
                return 0;
            }
            if (cat.contains("queue") && ft.contains("queue")) {
                return 0;
            }
        }
        return 1;
    }

    private String resolveIsolatedTargetUrl(UUID tenantId, MonitoredService service, String explicitOverride) {
        if (explicitOverride != null && !explicitOverride.isBlank()) {
            String trimmed = explicitOverride.trim();
            if (isUrlProductionLike(trimmed)) {
                return null;
            }
            return trimmed;
        }
        if (service.getApplicationId() != null) {
            Application app = applicationRepository.findByIdAndTenantId(service.getApplicationId(), tenantId).orElse(null);
            if (app != null && !ExperimentFailureType.isIsolatedEnvironmentAllowed(app.getEnvironment())) {
                return null;
            }
        }
        if (service.getHealthUrl() == null || isUrlProductionLike(service.getHealthUrl())) {
            return null;
        }
        try {
            URI uri = URI.create(service.getHealthUrl());
            if ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost())) {
                int p = uri.getPort();
                return uri.getScheme() + "://" + uri.getHost() + (p > 0 ? ":" + p : "");
            }
            if (service.getApplicationId() != null) {
                int p = uri.getPort();
                return uri.getScheme() + "://" + uri.getHost() + (p > 0 ? ":" + p : "");
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static boolean isUrlProductionLike(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("prod.") || lower.contains("production") || lower.contains("/prod")
                || lower.contains("example.com");
    }

    private ExperimentExecutionView awaitExecution(UUID tenantId, UUID executionId, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        ExperimentExecutionView latest = regressionService.getExecution(tenantId, executionId);
        while (System.currentTimeMillis() < deadline
                && (latest.status() == ExperimentStatus.PENDING || latest.status() == ExperimentStatus.RUNNING)) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            latest = regressionService.getExecution(tenantId, executionId);
        }
        return latest;
    }

    private Double fetchOptionalMlScore(
            UUID tenantId,
            MonitoredService primaryService,
            ChangeImpactAnalyzer.ChangeImpactResult impact,
            List<MatchedIncidentEvidence> matchedIncidents,
            int activeAnomalies,
            List<ExecutedExperimentSummary> experimentResults,
            DeploymentPolicyView policy
    ) {
        try {
            Boolean regPassed = null;
            if (!experimentResults.isEmpty()) {
                regPassed = experimentResults.stream().allMatch(e -> "PASSED".equals(e.outcome()));
            }
            List<CandidateHistoricalIncidentDto> histDtos = matchedIncidents.stream()
                    .map(m -> new CandidateHistoricalIncidentDto(
                            m.incidentId().toString(),
                            m.serviceName(),
                            m.title(),
                            m.rationale(),
                            m.severity(),
                            "",
                            null,
                            m.resolutionNote()
                    ))
                    .toList();

            String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
            ReleaseRiskResponseDto resp = mlClientService.evaluateReleaseRisk(new ReleaseRiskRequestDto(
                    corrId != null ? corrId : UUID.randomUUID().toString(),
                    tenantId.toString(),
                    null,
                    primaryService != null ? primaryService.getId().toString() : null,
                    primaryService != null ? primaryService.getName() : "tenant-wide",
                    "pr-release-check",
                    null,
                    impact.changedComponents(),
                    impact.changedFiles(),
                    histDtos,
                    activeAnomalies,
                    new ReleaseTestResultsDto(
                            experimentResults.size(),
                            (int) experimentResults.stream().filter(e -> "PASSED".equals(e.outcome())).count(),
                            (int) experimentResults.stream().filter(e -> !"PASSED".equals(e.outcome())).count(),
                            regPassed
                    ),
                    new ReleasePolicyDto(policy.warnRiskThreshold(), policy.blockRiskThreshold(), policy.requireRegressionExecution())
            ));
            if (resp != null && "HYBRID_POLICY_AND_SIMILARITY".equals(resp.scoringMode())) {
                return resp.riskScore();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private record RiskAssessmentCalc(
            double finalScore,
            DeploymentDecision decision,
            List<String> riskFactors,
            String evidenceExplanation
    ) {}

    private RiskAssessmentCalc calculatePolicyDecision(
            ChangeImpactAnalyzer.ChangeImpactResult impact,
            List<MatchedIncidentEvidence> matchedIncidents,
            int activeAnomalies,
            List<FailureScenario> selectedScenarios,
            List<ExecutedExperimentSummary> experimentResults,
            boolean experimentsActuallyExecuted,
            List<String> skippedExperimentNotes,
            boolean missingHistoricalData,
            boolean githubPermissionsComplete,
            List<String> githubPermissionNotes,
            Double mlRiskScore,
            DeploymentPolicyView policy
    ) {
        List<String> factors = new ArrayList<>();
        double detScore = 8.0;

        long highConfigChanges = impact.configChanges().stream().filter(c -> "HIGH".equals(c.riskSignal())).count();
        long medConfigChanges = impact.configChanges().stream().filter(c -> !"HIGH".equals(c.riskSignal())).count();
        if (highConfigChanges > 0) {
            detScore += Math.min(30.0, highConfigChanges * 15.0);
            factors.add(highConfigChanges + " high-risk reliability configuration change(s) detected (retry/pool/timeout/db)");
        } else if (medConfigChanges > 0) {
            detScore += Math.min(15.0, medConfigChanges * 8.0);
            factors.add(medConfigChanges + " configuration file modification(s) detected");
        }

        if (!matchedIncidents.isEmpty()) {
            double incBoost = Math.min(30.0, matchedIncidents.size() * 14.0
                    + (matchedIncidents.stream().anyMatch(m -> "CRITICAL".equals(m.severity())) ? 10.0 : 0.0));
            detScore += incBoost;
            factors.add("Matched " + matchedIncidents.size() + " historical incident(s) (top match: '"
                    + matchedIncidents.get(0).title() + "', similarity=" + matchedIncidents.get(0).similarityScore() + ")");
        }

        if (activeAnomalies > 0) {
            detScore += Math.min(20.0, activeAnomalies * 9.0);
            factors.add(activeAnomalies + " active anomaly signal(s) on impacted services");
        }

        boolean anyExperimentFailed = false;
        boolean allExperimentsPassed = false;
        if (experimentsActuallyExecuted) {
            long passedRuns = experimentResults.stream().filter(e -> "PASSED".equals(e.outcome())).count();
            long failedRuns = experimentResults.size() - passedRuns;
            if (failedRuns > 0) {
                anyExperimentFailed = true;
                detScore = Math.max(detScore + 35.0, policy.blockRiskThreshold() + 10.0);
                factors.add(failedRuns + " regression experiment(s) FAILED verification criteria");
            } else {
                allExperimentsPassed = true;
                detScore = Math.max(5.0, detScore - 22.0);
                factors.add("Executed " + passedRuns + " isolated regression experiment(s); all reproduced failure and verified recovery");
            }
        } else {
            factors.add("No regression experiment was executed for this release");
            factors.addAll(skippedExperimentNotes);
        }

        if (!githubPermissionsComplete) {
            detScore += 14.0;
            factors.add("Incomplete GitHub permissions limited automated file/diff inspection");
            factors.addAll(githubPermissionNotes);
        }
        if (missingHistoricalData) {
            detScore += 10.0;
            factors.add("Insufficient historical incident baseline for one or more impacted services");
        }

        // Bounded blend with ML score if available; ML alone NEVER forces a BLOCK decision
        double blended = mlRiskScore != null ? (0.82 * detScore + 0.18 * mlRiskScore) : detScore;
        double finalScore = Math.round(Math.min(100.0, Math.max(0.0, blended)) * 100.0) / 100.0;

        List<String> blockReasons = new ArrayList<>();
        List<String> warnReasons = new ArrayList<>();

        if (policy.blockOnFailedExperiment() && anyExperimentFailed) {
            blockReasons.add("Policy '" + policy.name() + "' blocks release when an executed regression experiment fails verification");
        } else if (anyExperimentFailed) {
            warnReasons.add("One or more regression experiments failed verification criteria");
        }
        if (detScore >= policy.blockRiskThreshold() && (!matchedIncidents.isEmpty() || highConfigChanges > 0 || activeAnomalies > 0)) {
            blockReasons.add("Concrete failure risk score (" + finalScore + ") reached block threshold (" + policy.blockRiskThreshold() + ")");
        }

        if (policy.requireRegressionExecution() && !experimentsActuallyExecuted) {
            warnReasons.add("Policy requires verified regression experiment execution, but none executed");
        }
        if (policy.warnOnIncompleteGithubPerms() && !githubPermissionsComplete) {
            warnReasons.add("Policy warns when GitHub repository permissions are incomplete or missing");
        }
        if (policy.warnOnMissingHistory() && missingHistoricalData && !allExperimentsPassed) {
            warnReasons.add("Policy warns when historical incident data is missing for affected components");
        }
        if (finalScore >= policy.warnRiskThreshold()) {
            warnReasons.add("Risk score (" + finalScore + ") meets or exceeds warn threshold (" + policy.warnRiskThreshold() + ")");
        }
        if (highConfigChanges > 0 && !allExperimentsPassed) {
            warnReasons.add("High-risk configuration change lacks passing regression verification");
        }

        DeploymentDecision decision;
        if (!blockReasons.isEmpty()) {
            decision = DeploymentDecision.BLOCK;
            factors.addAll(blockReasons);
        } else if (!warnReasons.isEmpty()) {
            decision = DeploymentDecision.WARNING;
            factors.addAll(warnReasons);
        } else {
            decision = DeploymentDecision.PASS;
        }

        StringBuilder explanation = new StringBuilder();
        explanation.append("Decision=").append(decision).append(" (riskScore=").append(finalScore)
                .append(", policy='").append(policy.name()).append("'). ");
        explanation.append("Impacted components: ").append(impact.changedComponents().isEmpty() ? "none" : String.join(", ", impact.changedComponents())).append(". ");
        explanation.append("Config changes: ").append(impact.configChanges().size()).append(". ");
        explanation.append("Matched historical incidents: ").append(matchedIncidents.size()).append(". ");
        if (experimentsActuallyExecuted) {
            explanation.append("Executed ").append(experimentResults.size()).append(" regression scenario(s): ")
                    .append(allExperimentsPassed ? "ALL PASSED." : "FAILURE DETECTED.");
        } else {
            explanation.append("No regression experiment was executed for this assessment.");
        }

        return new RiskAssessmentCalc(finalScore, decision, factors, explanation.toString());
    }

    private String resolveNoteForIncident(UUID tenantId, Incident inc) {
        if (inc.getStatus() != IncidentStatus.RESOLVED) return null;
        return incidentEventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(inc.getId(), tenantId).stream()
                .filter(e -> e.getEventType() == IncidentEventType.RESOLVED)
                .map(IncidentEvent::getMessage)
                .reduce((first, second) -> second)
                .orElse("Resolved incident");
    }

    private DeploymentAssessmentView toView(DeploymentAssessment a, String serviceName) {
        return new DeploymentAssessmentView(
                a.getId(),
                a.getTenantId(),
                a.getServiceId(),
                serviceName,
                a.getGithubConnectionId(),
                a.getPolicyId(),
                a.getEventSource(),
                a.getRepoFullName(),
                a.getPrNumber(),
                a.getCommitSha(),
                a.getReleaseTag(),
                a.getTargetEnvironment(),
                readList(a.getChangedFilesJson(), new TypeReference<>() {}),
                readList(a.getChangedComponentsJson(), new TypeReference<>() {}),
                readList(a.getConfigChangesJson(), new TypeReference<>() {}),
                readList(a.getMatchedIncidentsJson(), new TypeReference<>() {}),
                readList(a.getSelectedScenarioIdsJson(), new TypeReference<>() {}),
                readList(a.getExperimentResultsJson(), new TypeReference<>() {}),
                readList(a.getMeasuredMetricsJson(), new TypeReference<>() {}),
                a.isExperimentsActuallyExecuted(),
                a.getRiskScore(),
                a.getMlRiskScore(),
                a.getDecision(),
                readList(a.getRiskFactorsJson(), new TypeReference<>() {}),
                readJson(a.getPolicyAppliedJson(), DeploymentPolicyView.class),
                a.getEvidenceExplanation(),
                a.isMissingHistoricalData(),
                a.isGithubPermissionsComplete(),
                a.getCreatedAt()
        );
    }

    private record ParsedWebhookPayload(
            String eventSource,
            Integer prNumber,
            String commitSha,
            String releaseTag,
            String targetEnvironment,
            List<String> changedFiles,
            String contextText
    ) {}

    private ParsedWebhookPayload parseWebhookPayload(String eventType, JsonNode root) {
        LinkedHashSet<String> files = new LinkedHashSet<>();
        StringBuilder context = new StringBuilder();
        Integer prNumber = null;
        String commitSha = null;
        String releaseTag = null;
        String targetEnv = "STAGING";
        String source = eventType.toUpperCase(Locale.ROOT);

        if ("pull_request".equals(eventType)) {
            source = "PULL_REQUEST";
            JsonNode pr = root.path("pull_request");
            prNumber = pr.path("number").asInt(0);
            if (prNumber == 0) prNumber = null;
            commitSha = pr.path("head").path("sha").asString(null);
            context.append(pr.path("title").asString("")).append(" ").append(pr.path("body").asString(""));
            addFilesArray(pr.path("changed_files_list"), files);
            addFilesArray(root.path("changed_files"), files);
        } else if ("push".equals(eventType)) {
            source = "COMMIT";
            commitSha = root.path("head_commit").path("id").asString(root.path("after").asString(null));
            context.append(root.path("ref").asString("")).append(" ");
            JsonNode commits = root.path("commits");
            if (commits.isArray()) {
                for (JsonNode c : commits) {
                    if (commitSha == null) commitSha = c.path("id").asString(null);
                    context.append(c.path("message").asString("")).append(" ");
                    addFilesArray(c.path("added"), files);
                    addFilesArray(c.path("modified"), files);
                    addFilesArray(c.path("removed"), files);
                }
            }
        } else if ("release".equals(eventType)) {
            source = "RELEASE";
            JsonNode rel = root.path("release");
            releaseTag = rel.path("tag_name").asString(null);
            commitSha = rel.path("target_commitish").asString(null);
            context.append(rel.path("name").asString("")).append(" ").append(rel.path("body").asString(""));
            addFilesArray(root.path("changed_files"), files);
        } else if ("deployment".equals(eventType) || "deployment_status".equals(eventType)) {
            source = "DEPLOYMENT";
            JsonNode dep = root.path("deployment");
            targetEnv = dep.path("environment").asString("STAGING").toUpperCase(Locale.ROOT);
            commitSha = dep.path("sha").asString(null);
            releaseTag = dep.path("ref").asString(null);
            context.append(dep.path("description").asString("")).append(" ").append(releaseTag != null ? releaseTag : "");
            addFilesArray(root.path("changed_files"), files);
        }

        return new ParsedWebhookPayload(source, prNumber, commitSha, releaseTag, targetEnv, new ArrayList<>(files), context.toString());
    }

    private static void addFilesArray(JsonNode arr, Set<String> target) {
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                String val = n.asString("");
                if (!val.isBlank()) target.add(val.trim());
            }
        }
    }

    private static String summarizeWebhook(String eventType, JsonNode root) {
        if ("pull_request".equals(eventType)) {
            return "PR #" + root.path("pull_request").path("number").asInt(0) + ": "
                    + root.path("pull_request").path("title").asString("Pull Request");
        }
        if ("release".equals(eventType)) {
            return "Release " + root.path("release").path("tag_name").asString("");
        }
        if ("deployment".equals(eventType) || "deployment_status".equals(eventType)) {
            return "Deployment env=" + root.path("deployment").path("environment").asString("staging")
                    + " ref=" + root.path("deployment").path("ref").asString("");
        }
        return "Push ref=" + root.path("ref").asString("main");
    }

    private static String buildContextText(EvaluateDeploymentRequest req) {
        StringBuilder sb = new StringBuilder();
        if (req.repoFullName() != null) sb.append(req.repoFullName()).append(" ");
        if (req.releaseTag() != null) sb.append(req.releaseTag()).append(" ");
        if (req.commitSha() != null) sb.append(req.commitSha()).append(" ");
        if (req.changedFiles() != null) sb.append(String.join(" ", req.changedFiles()));
        return sb.toString();
    }

    private static void verifyHmacSignature(String secret, String signatureHeader, String rawPayload) {
        if (signatureHeader == null || !signatureHeader.startsWith("sha256=")) {
            throw new AccessDeniedException("Missing GitHub X-Hub-Signature-256 header");
        }
        String expected = GitHubIntegrationService.computeHmacSha256(secret, rawPayload);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signatureHeader.trim().getBytes(StandardCharsets.UTF_8)
        )) {
            throw new AccessDeniedException("Invalid GitHub webhook signature");
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception ex) {
            return UUID.randomUUID().toString();
        }
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception ex) {
            return null;
        }
    }

    private <T> List<T> readList(String json, TypeReference<List<T>> ref) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, ref);
        } catch (Exception ex) {
            return List.of();
        }
    }
}
