package com.liveops.modules.experiments;

import com.liveops.domain.Incident;
import com.liveops.domain.MonitoredService;
import com.liveops.modules.applications.Application;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.ConflictException;
import com.liveops.service.NotFoundException;
import com.liveops.service.UrlSecurityValidator;
import jakarta.annotation.PreDestroy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class RegressionScenarioService {

    private final FailureScenarioRepository scenarioRepository;
    private final FailureScenarioVersionRepository versionRepository;
    private final ExperimentExecutionRepository executionRepository;
    private final IncidentRepository incidentRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final ApplicationRepository applicationRepository;
    private final IncidentToScenarioGenerator scenarioGenerator;
    private final AllowlistedFaultExecutor faultExecutor;
    private final ExperimentVerificationEvaluator evaluator;
    private final UrlSecurityValidator urlSecurityValidator;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService timeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "liveops-experiment-timeout");
        t.setDaemon(true);
        return t;
    });

    private final ConcurrentHashMap<UUID, UUID> activeServiceExecutions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, RunningHandle> runningHandles = new ConcurrentHashMap<>();

    private record RunningHandle(AtomicBoolean cancelled, AtomicBoolean timedOut, Future<?> future) {}

    public RegressionScenarioService(
            FailureScenarioRepository scenarioRepository,
            FailureScenarioVersionRepository versionRepository,
            ExperimentExecutionRepository executionRepository,
            IncidentRepository incidentRepository,
            MonitoredServiceRepository serviceRepository,
            ApplicationRepository applicationRepository,
            IncidentToScenarioGenerator scenarioGenerator,
            AllowlistedFaultExecutor faultExecutor,
            ExperimentVerificationEvaluator evaluator,
            UrlSecurityValidator urlSecurityValidator,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager txManager
    ) {
        this.scenarioRepository = scenarioRepository;
        this.versionRepository = versionRepository;
        this.executionRepository = executionRepository;
        this.incidentRepository = incidentRepository;
        this.serviceRepository = serviceRepository;
        this.applicationRepository = applicationRepository;
        this.scenarioGenerator = scenarioGenerator;
        this.faultExecutor = faultExecutor;
        this.evaluator = evaluator;
        this.urlSecurityValidator = urlSecurityValidator;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    @PreDestroy
    void shutdown() {
        executorService.shutdownNow();
        timeoutScheduler.shutdownNow();
    }

    @Transactional
    public FailureScenarioView generateFromResolvedIncident(
            LiveOpsPrincipal principal,
            UUID incidentId,
            GenerateScenarioRequest request
    ) {
        UUID tenantId = principal.tenantId();
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        if (incident.getServiceId() == null) {
            throw new BadRequestException("Incident is not linked to a monitored service");
        }
        MonitoredService service = serviceRepository.findByIdAndTenantId(incident.getServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        var candidate = scenarioGenerator.analyzeAndBuildCandidate(
                tenantId,
                incident,
                service,
                request != null ? request.targetEnvironment() : null,
                request != null ? request.failureTypeOverride() : null,
                request != null ? request.customTitle() : null
        );

        Instant now = Instant.now();
        UUID scenarioId = UUID.randomUUID();
        FailureScenario scenario = new FailureScenario(
                scenarioId,
                tenantId,
                incident.getId(),
                service.getId(),
                candidate.title(),
                candidate.failureType(),
                candidate.targetEnvironment(),
                ScenarioStatus.CANDIDATE,
                1,
                candidate.failureSignature(),
                writeJson(candidate.historicalIncidentIds()),
                null,
                principal.userId(),
                now
        );
        scenarioRepository.save(scenario);

        FailureScenarioVersion version = new FailureScenarioVersion(
                UUID.randomUUID(),
                scenarioId,
                tenantId,
                1,
                candidate.title(),
                candidate.description(),
                service.getId(),
                candidate.targetEnvironment(),
                candidate.failureType(),
                candidate.failureType().getAllowlistedAction(),
                writeJson(candidate.preconditions()),
                writeJson(candidate.faultParameters()),
                candidate.expectedSystemBehaviour(),
                candidate.expectedRecoveryBehaviour(),
                writeJson(candidate.resourceLimits()),
                candidate.timeoutSeconds(),
                candidate.cleanupProcedure(),
                writeJson(candidate.verificationCriteria()),
                writeJson(candidate.selectedMetrics()),
                writeJson(candidate.selectedEvents()),
                writeJson(candidate.historicalIncidentIds()),
                candidate.failureSignature(),
                "INCIDENT_ANALYSIS",
                "Initial candidate scenario generated from resolved incident " + incident.getId(),
                principal.userId(),
                now
        );
        versionRepository.save(version);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_GENERATED",
                "FAILURE_SCENARIO",
                scenarioId.toString(),
                "Generated from incident=" + incidentId + ", type=" + candidate.failureType() + ", env=" + candidate.targetEnvironment()
        );

        return toScenarioView(scenario, service, List.of(version));
    }

    @Transactional
    public FailureScenarioView createScenario(LiveOpsPrincipal principal, CreateScenarioRequest req) {
        UUID tenantId = principal.tenantId();
        MonitoredService service = serviceRepository.findByIdAndTenantId(req.targetServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        if (req.sourceIncidentId() != null) {
            incidentRepository.findByIdAndTenantId(req.sourceIncidentId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Source incident not found"));
        }

        String env = normalizeAndValidateEnvironment(req.targetEnvironment());
        FaultParametersSpec faultParams = normalizeFaultParams(req.failureType(), req.faultParameters(), service);
        ResourceLimitsSpec resourceLimits = normalizeResourceLimits(req.resourceLimits(), req.failureType());
        PreconditionsSpec preconditions = req.preconditions() != null
                ? req.preconditions()
                : new PreconditionsSpec(service.getHealthUrl(), 5.0, 500.0, true);
        VerificationCriteriaSpec criteria = req.verificationCriteria() != null
                ? req.verificationCriteria()
                : scenarioGenerator.defaultCriteria(req.failureType());
        String cleanup = (req.cleanupProcedure() != null && !req.cleanupProcedure().isBlank())
                ? req.cleanupProcedure().trim()
                : req.failureType().getDefaultCleanupProcedure();

        Instant now = Instant.now();
        UUID scenarioId = UUID.randomUUID();
        FailureScenario scenario = new FailureScenario(
                scenarioId,
                tenantId,
                req.sourceIncidentId(),
                service.getId(),
                req.title().trim(),
                req.failureType(),
                env,
                ScenarioStatus.CANDIDATE,
                1,
                null,
                "[]",
                null,
                principal.userId(),
                now
        );
        scenarioRepository.save(scenario);

        FailureScenarioVersion version = new FailureScenarioVersion(
                UUID.randomUUID(),
                scenarioId,
                tenantId,
                1,
                req.title().trim(),
                req.description(),
                service.getId(),
                env,
                req.failureType(),
                req.failureType().getAllowlistedAction(),
                writeJson(preconditions),
                writeJson(faultParams),
                req.expectedSystemBehaviour().trim(),
                req.expectedRecoveryBehaviour().trim(),
                writeJson(resourceLimits),
                req.timeoutSeconds(),
                cleanup,
                writeJson(criteria),
                "[]",
                "[]",
                "[]",
                null,
                "MANUAL",
                "Manual scenario creation",
                principal.userId(),
                now
        );
        versionRepository.save(version);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_CREATED",
                "FAILURE_SCENARIO",
                scenarioId.toString(),
                "type=" + req.failureType() + ", env=" + env
        );

        return toScenarioView(scenario, service, List.of(version));
    }

    @Transactional
    public FailureScenarioView updateScenario(
            LiveOpsPrincipal principal,
            UUID scenarioId,
            UpdateScenarioRequest req
    ) {
        UUID tenantId = principal.tenantId();
        FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Failure scenario not found"));
        if (scenario.getStatus() == ScenarioStatus.ARCHIVED) {
            throw new BadRequestException("Archived scenarios cannot be edited");
        }

        MonitoredService service = serviceRepository.findByIdAndTenantId(scenario.getTargetServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        String env = normalizeAndValidateEnvironment(req.targetEnvironment());
        FaultParametersSpec faultParams = normalizeFaultParams(req.failureType(), req.faultParameters(), service);
        ResourceLimitsSpec resourceLimits = normalizeResourceLimits(req.resourceLimits(), req.failureType());

        List<FailureScenarioVersion> existingVersions =
                versionRepository.findByScenarioIdAndTenantIdOrderByVersionNumberDesc(scenarioId, tenantId);
        FailureScenarioVersion previous = existingVersions.isEmpty() ? null : existingVersions.get(0);

        int nextVersionNum = scenario.getLatestVersion() + 1;
        Instant now = Instant.now();

        PreconditionsSpec preconditions = req.preconditions() != null
                ? req.preconditions()
                : (previous != null ? readJson(previous.getPreconditionsJson(), PreconditionsSpec.class)
                : new PreconditionsSpec(service.getHealthUrl(), 5.0, 500.0, true));
        VerificationCriteriaSpec criteria = req.verificationCriteria() != null
                ? req.verificationCriteria()
                : scenarioGenerator.defaultCriteria(req.failureType());
        String cleanup = (req.cleanupProcedure() != null && !req.cleanupProcedure().isBlank())
                ? req.cleanupProcedure().trim()
                : req.failureType().getDefaultCleanupProcedure();

        scenario.applyNewVersion(req.title().trim(), req.failureType(), env, nextVersionNum, now);
        scenarioRepository.save(scenario);

        FailureScenarioVersion newVersion = new FailureScenarioVersion(
                UUID.randomUUID(),
                scenarioId,
                tenantId,
                nextVersionNum,
                req.title().trim(),
                req.description(),
                service.getId(),
                env,
                req.failureType(),
                req.failureType().getAllowlistedAction(),
                writeJson(preconditions),
                writeJson(faultParams),
                req.expectedSystemBehaviour().trim(),
                req.expectedRecoveryBehaviour().trim(),
                writeJson(resourceLimits),
                req.timeoutSeconds(),
                cleanup,
                writeJson(criteria),
                previous != null ? previous.getSelectedMetricsJson() : "[]",
                previous != null ? previous.getSelectedEventsJson() : "[]",
                previous != null ? previous.getHistoricalIncidentIdsJson() : "[]",
                scenario.getFailureSignature(),
                "ENGINEER_EDIT",
                (req.changeSummary() != null && !req.changeSummary().isBlank())
                        ? req.changeSummary().trim()
                        : "Updated scenario parameters to v" + nextVersionNum,
                principal.userId(),
                now
        );
        versionRepository.save(newVersion);

        List<FailureScenarioVersion> allVersions = new ArrayList<>();
        allVersions.add(newVersion);
        allVersions.addAll(existingVersions);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_UPDATED",
                "FAILURE_SCENARIO",
                scenarioId.toString(),
                "version=v" + nextVersionNum + ", type=" + req.failureType()
        );

        return toScenarioView(scenario, service, allVersions);
    }

    @Transactional
    public FailureScenarioView approveScenario(
            LiveOpsPrincipal principal,
            UUID scenarioId,
            ApproveScenarioRequest req
    ) {
        UUID tenantId = principal.tenantId();
        FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Failure scenario not found"));
        if (scenario.getStatus() == ScenarioStatus.ARCHIVED) {
            throw new BadRequestException("Archived scenarios cannot be approved");
        }

        scenario.approve(principal.userId(), req != null ? req.comment() : null, Instant.now());
        scenarioRepository.save(scenario);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_APPROVED",
                "FAILURE_SCENARIO",
                scenarioId.toString(),
                "Approved version v" + scenario.getLatestVersion()
        );

        return getScenario(tenantId, scenarioId);
    }

    @Transactional
    public FailureScenarioView archiveScenario(LiveOpsPrincipal principal, UUID scenarioId) {
        UUID tenantId = principal.tenantId();
        FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Failure scenario not found"));

        scenario.archive(Instant.now());
        scenarioRepository.save(scenario);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_ARCHIVED",
                "FAILURE_SCENARIO",
                scenarioId.toString(),
                "Archived scenario"
        );
        return getScenario(tenantId, scenarioId);
    }

    @Transactional
    public FailureScenarioView cloneScenario(
            LiveOpsPrincipal principal,
            UUID scenarioId,
            CloneScenarioRequest req
    ) {
        UUID tenantId = principal.tenantId();
        FailureScenario source = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Source failure scenario not found"));
        FailureScenarioVersion sourceVersion = versionRepository
                .findByScenarioIdAndTenantIdAndVersionNumber(scenarioId, tenantId, source.getLatestVersion())
                .orElseThrow(() -> new NotFoundException("Source scenario version not found"));

        UUID targetServiceId = req != null && req.targetServiceId() != null
                ? req.targetServiceId()
                : source.getTargetServiceId();
        MonitoredService service = serviceRepository.findByIdAndTenantId(targetServiceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        String targetEnv = req != null && req.targetEnvironment() != null && !req.targetEnvironment().isBlank()
                ? normalizeAndValidateEnvironment(req.targetEnvironment())
                : source.getTargetEnvironment();
        String title = req != null && req.title() != null && !req.title().isBlank()
                ? req.title().trim()
                : "[Reuse] " + source.getTitle();

        Instant now = Instant.now();
        source.incrementReuse(now);
        scenarioRepository.save(source);

        UUID cloneId = UUID.randomUUID();
        FailureScenario cloned = new FailureScenario(
                cloneId,
                tenantId,
                source.getSourceIncidentId(),
                service.getId(),
                title.length() > 200 ? title.substring(0, 200) : title,
                source.getFailureType(),
                targetEnv,
                ScenarioStatus.CANDIDATE,
                1,
                source.getFailureSignature(),
                source.getHistoricalIncidentIdsJson(),
                source.getId(),
                principal.userId(),
                now
        );
        scenarioRepository.save(cloned);

        FailureScenarioVersion clonedVersion = new FailureScenarioVersion(
                UUID.randomUUID(),
                cloneId,
                tenantId,
                1,
                cloned.getTitle(),
                sourceVersion.getDescription(),
                service.getId(),
                targetEnv,
                sourceVersion.getFailureType(),
                sourceVersion.getAllowlistedAction(),
                sourceVersion.getPreconditionsJson(),
                sourceVersion.getFaultParametersJson(),
                sourceVersion.getExpectedSystemBehaviour(),
                sourceVersion.getExpectedRecoveryBehaviour(),
                sourceVersion.getResourceLimitsJson(),
                sourceVersion.getTimeoutSeconds(),
                sourceVersion.getCleanupProcedure(),
                sourceVersion.getVerificationCriteriaJson(),
                sourceVersion.getSelectedMetricsJson(),
                sourceVersion.getSelectedEventsJson(),
                sourceVersion.getHistoricalIncidentIdsJson(),
                sourceVersion.getFailureSignature(),
                "SCENARIO_CLONE",
                "Cloned from scenario " + source.getId() + " v" + sourceVersion.getVersionNumber(),
                principal.userId(),
                now
        );
        versionRepository.save(clonedVersion);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REGRESSION_SCENARIO_CLONED",
                "FAILURE_SCENARIO",
                cloneId.toString(),
                "Cloned from " + source.getId() + " for service " + service.getName()
        );

        return toScenarioView(cloned, service, List.of(clonedVersion));
    }

    @Transactional(readOnly = true)
    public List<FailureScenarioView> listScenarios(
            UUID tenantId,
            boolean verifiedOnly,
            UUID serviceId,
            ExperimentFailureType failureType,
            ScenarioStatus status
    ) {
        List<FailureScenario> scenarios = verifiedOnly
                ? scenarioRepository.findByTenantIdAndStatusOrderByUpdatedAtDesc(tenantId, ScenarioStatus.VERIFIED)
                : scenarioRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);

        Map<UUID, MonitoredService> serviceMap = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> serviceMap.put(s.getId(), s));

        return scenarios.stream()
                .filter(s -> serviceId == null || serviceId.equals(s.getTargetServiceId()))
                .filter(s -> failureType == null || failureType == s.getFailureType())
                .filter(s -> status == null || status == s.getStatus())
                .map(s -> {
                    List<FailureScenarioVersion> versions =
                            versionRepository.findByScenarioIdAndTenantIdOrderByVersionNumberDesc(s.getId(), tenantId);
                    return toScenarioView(s, serviceMap.get(s.getTargetServiceId()), versions);
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public FailureScenarioView getScenario(UUID tenantId, UUID scenarioId) {
        FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Failure scenario not found"));
        MonitoredService service = serviceRepository.findByIdAndTenantId(scenario.getTargetServiceId(), tenantId)
                .orElse(null);
        List<FailureScenarioVersion> versions =
                versionRepository.findByScenarioIdAndTenantIdOrderByVersionNumberDesc(scenarioId, tenantId);
        return toScenarioView(scenario, service, versions);
    }

    @Transactional(readOnly = true)
    public RegressionSuiteSummaryView getSuiteSummary(UUID tenantId) {
        List<FailureScenario> scenarios = scenarioRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        long candidate = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.CANDIDATE).count();
        long approved = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.APPROVED).count();
        long verified = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.VERIFIED).count();
        long archived = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.ARCHIVED).count();
        long coveredServices = scenarios.stream()
                .filter(s -> s.getStatus() == ScenarioStatus.VERIFIED)
                .map(FailureScenario::getTargetServiceId)
                .distinct()
                .count();

        List<ExperimentExecution> executions = executionRepository.findByTenantIdOrderByStartedAtDesc(
                tenantId, PageRequest.of(0, 500));
        long passed = executions.stream().filter(e -> e.getOutcome() == ExperimentOutcome.PASSED).count();

        return new RegressionSuiteSummaryView(
                scenarios.size(),
                candidate,
                approved,
                verified,
                archived,
                executions.size(),
                passed,
                coveredServices
        );
    }

    public ExperimentExecutionView executeScenario(
            LiveOpsPrincipal principal,
            UUID scenarioId,
            ExecuteScenarioRequest req
    ) {
        UUID tenantId = principal.tenantId();
        FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId)
                .orElseThrow(() -> new NotFoundException("Failure scenario not found"));
        if (scenario.getStatus() != ScenarioStatus.APPROVED && scenario.getStatus() != ScenarioStatus.VERIFIED) {
            throw new BadRequestException(
                    "Scenario must be reviewed and APPROVED before execution (current status: " + scenario.getStatus() + ")");
        }

        int versionNum = (req != null && req.versionNumber() != null)
                ? req.versionNumber()
                : scenario.getLatestVersion();
        FailureScenarioVersion version = versionRepository
                .findByScenarioIdAndTenantIdAndVersionNumber(scenarioId, tenantId, versionNum)
                .orElseThrow(() -> new NotFoundException("Scenario version v" + versionNum + " not found"));

        MonitoredService service = serviceRepository.findByIdAndTenantId(scenario.getTargetServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        normalizeAndValidateEnvironment(version.getTargetEnvironment());
        String targetBaseUrl = resolveIsolatedExecutionUrl(tenantId, service, req);

        UUID executionId = UUID.randomUUID();
        UUID existing = activeServiceExecutions.putIfAbsent(service.getId(), executionId);
        if (existing != null) {
            throw new ConflictException("Another regression experiment (" + existing + ") is already running on this target service");
        }

        try {
            Instant startedAt = Instant.now();
            List<ExecutionLogEntry> initialLogs = new ArrayList<>();
            initialLogs.add(new ExecutionLogEntry(
                    startedAt,
                    "INIT",
                    "INFO",
                    "Starting isolated experiment for scenario v" + versionNum
                            + " [" + version.getFailureType().getAllowlistedAction() + "] against " + targetBaseUrl
            ));

            ExperimentExecution saved = txTemplate.execute(status -> {
                ExperimentExecution exec = new ExperimentExecution(
                        executionId,
                        tenantId,
                        scenario.getId(),
                        version.getId(),
                        versionNum,
                        service.getId(),
                        version.getTargetEnvironment(),
                        targetBaseUrl,
                        version.getFailureType(),
                        principal.userId(),
                        startedAt
                );
                exec.updateProgress(writeJson(initialLogs), null, null);
                return executionRepository.save(exec);
            });

            auditService.record(
                    tenantId,
                    principal.userId(),
                    principal.email(),
                    "EXPERIMENT_EXECUTION_STARTED",
                    "EXPERIMENT_EXECUTION",
                    executionId.toString(),
                    "scenario=" + scenarioId + ", v=" + versionNum + ", target=" + targetBaseUrl
            );

            AtomicBoolean cancelled = new AtomicBoolean(false);
            AtomicBoolean timedOut = new AtomicBoolean(false);

            Future<?> future = executorService.submit(() -> runIsolatedExperiment(
                    executionId,
                    tenantId,
                    scenario.getId(),
                    version,
                    service.getId(),
                    targetBaseUrl,
                    principal,
                    initialLogs,
                    cancelled,
                    timedOut
            ));

            runningHandles.put(executionId, new RunningHandle(cancelled, timedOut, future));

            timeoutScheduler.schedule(() -> {
                RunningHandle handle = runningHandles.get(executionId);
                if (handle != null && !handle.future().isDone()) {
                    timedOut.set(true);
                    cancelled.set(true);
                    handle.future().cancel(true);
                }
            }, Math.max(5, Math.min(120, version.getTimeoutSeconds())), TimeUnit.SECONDS);

            return toExecutionView(saved, scenario.getTitle(), service.getName());
        } catch (RuntimeException ex) {
            activeServiceExecutions.remove(service.getId(), executionId);
            runningHandles.remove(executionId);
            throw ex;
        }
    }

    public ExperimentExecutionView cancelExecution(LiveOpsPrincipal principal, UUID executionId) {
        UUID tenantId = principal.tenantId();
        ExperimentExecution execution = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Experiment execution not found"));

        if (execution.getStatus() == ExperimentStatus.RUNNING || execution.getStatus() == ExperimentStatus.PENDING) {
            RunningHandle handle = runningHandles.get(executionId);
            if (handle != null) {
                handle.cancelled().set(true);
                handle.future().cancel(true);
            }
            auditService.record(
                    tenantId,
                    principal.userId(),
                    principal.email(),
                    "EXPERIMENT_EXECUTION_CANCEL_REQUESTED",
                    "EXPERIMENT_EXECUTION",
                    executionId.toString(),
                    "Cancellation requested; cleanup will run immediately"
            );
        }
        return getExecution(tenantId, executionId);
    }

    @Transactional(readOnly = true)
    public List<ExperimentExecutionView> listExecutions(UUID tenantId, UUID scenarioId, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        List<ExperimentExecution> list = scenarioId != null
                ? executionRepository.findByTenantIdAndScenarioIdOrderByStartedAtDesc(
                        tenantId, scenarioId, PageRequest.of(0, safeLimit))
                : executionRepository.findByTenantIdOrderByStartedAtDesc(
                        tenantId, PageRequest.of(0, safeLimit));

        Map<UUID, FailureScenario> scenarioMap = new HashMap<>();
        scenarioRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId)
                .forEach(s -> scenarioMap.put(s.getId(), s));
        Map<UUID, MonitoredService> serviceMap = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> serviceMap.put(s.getId(), s));

        return list.stream()
                .map(exec -> {
                    FailureScenario s = scenarioMap.get(exec.getScenarioId());
                    MonitoredService svc = serviceMap.get(exec.getTargetServiceId());
                    return toExecutionView(
                            exec,
                            s != null ? s.getTitle() : "Scenario",
                            svc != null ? svc.getName() : "Service"
                    );
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public ExperimentExecutionView getExecution(UUID tenantId, UUID executionId) {
        ExperimentExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Experiment execution not found"));
        FailureScenario s = scenarioRepository.findByIdAndTenantId(exec.getScenarioId(), tenantId).orElse(null);
        MonitoredService svc = serviceRepository.findByIdAndTenantId(exec.getTargetServiceId(), tenantId).orElse(null);
        return toExecutionView(
                exec,
                s != null ? s.getTitle() : "Scenario",
                svc != null ? svc.getName() : "Service"
        );
    }

    private void runIsolatedExperiment(
            UUID executionId,
            UUID tenantId,
            UUID scenarioId,
            FailureScenarioVersion version,
            UUID serviceId,
            String targetBaseUrl,
            LiveOpsPrincipal principal,
            List<ExecutionLogEntry> logs,
            AtomicBoolean cancelled,
            AtomicBoolean timedOut
    ) {
        PreconditionsSpec preconditions = readJson(version.getPreconditionsJson(), PreconditionsSpec.class);
        FaultParametersSpec faultParams = readJson(version.getFaultParametersJson(), FaultParametersSpec.class);
        ResourceLimitsSpec resourceLimits = readJson(version.getResourceLimitsJson(), ResourceLimitsSpec.class);
        VerificationCriteriaSpec criteria = readJson(version.getVerificationCriteriaJson(), VerificationCriteriaSpec.class);

        String component = faultParams.targetComponent() != null ? faultParams.targetComponent() : "order-service";
        int boundedProbes = Math.min(faultParams.probeRequests(), resourceLimits.maxProbeRequests());

        MetricSnapshotView before = null;
        MetricSnapshotView during = null;
        MetricSnapshotView after = null;
        boolean faultInjected = false;
        boolean cleanupVerified = false;
        String errorMessage = null;
        ExperimentOutcome outcome = ExperimentOutcome.ERROR;
        ExperimentStatus finalStatus = ExperimentStatus.FAILED;
        CriteriaEvaluationView evaluation = null;

        try {
            // 1. Preconditions & Baseline metrics
            logs.add(new ExecutionLogEntry(Instant.now(), "PRECONDITION", "INFO",
                    "Capturing baseline health and metrics on " + component));
            before = faultExecutor.probeTarget(targetBaseUrl, component, 2, 1, cancelled::get);
            persistProgress(executionId, tenantId, logs, before, null);

            if (cancelled.get()) {
                throw new InterruptedException("Experiment cancelled during precondition phase");
            }

            if (preconditions.requireHealthyStart() && !before.healthy()) {
                outcome = ExperimentOutcome.PRECONDITION_FAILED;
                finalStatus = ExperimentStatus.FAILED;
                errorMessage = "Baseline health check failed with HTTP " + before.healthHttpStatus();
                logs.add(new ExecutionLogEntry(Instant.now(), "PRECONDITION", "ERROR", errorMessage));
                return;
            }
            if (before.errorRatePct() > preconditions.maxBaselineErrorRatePct()) {
                outcome = ExperimentOutcome.PRECONDITION_FAILED;
                finalStatus = ExperimentStatus.FAILED;
                errorMessage = "Baseline error rate (" + before.errorRatePct() + "%) exceeds precondition max ("
                        + preconditions.maxBaselineErrorRatePct() + "%)";
                logs.add(new ExecutionLogEntry(Instant.now(), "PRECONDITION", "ERROR", errorMessage));
                return;
            }

            // 2. Allowlisted Fault Injection
            logs.add(new ExecutionLogEntry(Instant.now(), "INJECT", "WARN",
                    "Executing allowlisted fault action: " + version.getAllowlistedAction()));
            List<String> activeAfterInject = faultExecutor.injectAllowlistedFault(
                    targetBaseUrl, version.getFailureType(), faultParams, resourceLimits);
            faultInjected = true;
            logs.add(new ExecutionLogEntry(Instant.now(), "INJECT", "INFO",
                    "Active faults confirmed on target: " + activeAfterInject));

            // Wait up to faultDurationSeconds (checking cancellation frequently)
            int holdMs = Math.min(5000, Math.max(200, faultParams.faultDurationSeconds() * 500));
            for (int slept = 0; slept < holdMs && !cancelled.get(); slept += 150) {
                Thread.sleep(150);
            }
            if (cancelled.get()) {
                throw new InterruptedException("Experiment cancelled during fault window");
            }

            // 3. Controlled Probe Under Fault
            logs.add(new ExecutionLogEntry(Instant.now(), "PROBE", "INFO",
                    "Sending " + boundedProbes + " bounded probes to measure failure reproduction"));
            during = faultExecutor.probeTarget(
                    targetBaseUrl, component, boundedProbes, resourceLimits.maxConcurrentProbes(), cancelled::get);
            persistProgress(executionId, tenantId, logs, before, during);
            logs.add(new ExecutionLogEntry(Instant.now(), "PROBE", "INFO",
                    "During-fault metrics: errorRate=" + during.errorRatePct()
                            + "%, latency=" + during.avgLatencyMs() + "ms, dbPool=" + during.dbPoolUsagePct()
                            + "%, queue=" + during.queueDepth() + ", failures=" + during.probeFailures() + "/" + during.probeTotal()));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            errorMessage = timedOut.get()
                    ? "Execution exceeded timeout limit of " + version.getTimeoutSeconds() + "s"
                    : "Execution cancelled by operator";
            logs.add(new ExecutionLogEntry(Instant.now(), "CONTROL", "WARN", errorMessage));
        } catch (Exception ex) {
            errorMessage = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            logs.add(new ExecutionLogEntry(Instant.now(), "ERROR", "ERROR", "Experiment error: " + errorMessage));
        } finally {
            // Clear interrupt flag so guaranteed cleanup HTTP calls can execute cleanly after cancel/timeout
            boolean wasInterrupted = Thread.interrupted();
            // 4. Guaranteed Cleanup & Recovery Verification
            if (faultInjected) {
                logs.add(new ExecutionLogEntry(Instant.now(), "CLEANUP", "INFO",
                        "Executing guaranteed cleanup: " + version.getCleanupProcedure()));
                cleanupVerified = faultExecutor.resetAllowlistedFaults(targetBaseUrl, version.getFailureType());
                logs.add(new ExecutionLogEntry(
                        Instant.now(),
                        "CLEANUP",
                        cleanupVerified ? "INFO" : "ERROR",
                        cleanupVerified ? "Target fault reset succeeded" : "Target fault reset returned non-2xx"
                ));

                if (!cancelled.get() && !timedOut.get() && !wasInterrupted) {
                    after = faultExecutor.probeTarget(targetBaseUrl, component, 2, 1, () -> false);
                    logs.add(new ExecutionLogEntry(Instant.now(), "VERIFY_RECOVERY", "INFO",
                            "Post-cleanup recovery metrics: healthy=" + after.healthy()
                                    + ", errorRate=" + after.errorRatePct()
                                    + "%, latency=" + after.avgLatencyMs() + "ms"));
                }
            } else {
                cleanupVerified = true;
            }

            if (timedOut.get()) {
                finalStatus = ExperimentStatus.TIMED_OUT;
                outcome = ExperimentOutcome.TIMED_OUT;
            } else if (cancelled.get()) {
                finalStatus = ExperimentStatus.CANCELLED;
                outcome = ExperimentOutcome.CANCELLED;
            } else if (outcome != ExperimentOutcome.PRECONDITION_FAILED && during != null) {
                evaluation = evaluator.evaluate(
                        version.getFailureType(), before, during, after, cleanupVerified, criteria);
                if (evaluation.passed()) {
                    finalStatus = ExperimentStatus.COMPLETED;
                    outcome = ExperimentOutcome.PASSED;
                } else {
                    finalStatus = ExperimentStatus.FAILED;
                    outcome = evaluation.failureReproduced()
                            ? ExperimentOutcome.FAILED_RECOVERY_UNVERIFIED
                            : ExperimentOutcome.FAILED_NOT_REPRODUCED;
                }
                logs.add(new ExecutionLogEntry(
                        Instant.now(),
                        "EVALUATION",
                        evaluation.passed() ? "INFO" : "WARN",
                        evaluation.summary()
                ));
            } else if (outcome != ExperimentOutcome.PRECONDITION_FAILED) {
                finalStatus = ExperimentStatus.FAILED;
                outcome = ExperimentOutcome.ERROR;
            }

            MetricsDeltaView delta = evaluator.computeDelta(before, during, after);
            String evidenceSummary = buildEvidenceSummary(version, outcome, delta, evaluation);

            ExperimentStatus commitStatus = finalStatus;
            ExperimentOutcome commitOutcome = outcome;
            boolean commitRepro = evaluation != null && evaluation.failureReproduced();
            boolean commitRecov = evaluation != null && evaluation.recoveryVerified();
            boolean commitCleanup = cleanupVerified;
            MetricSnapshotView commitBefore = before;
            MetricSnapshotView commitDuring = during;
            MetricSnapshotView commitAfter = after;
            CriteriaEvaluationView commitEval = evaluation;
            String commitErr = errorMessage;

            txTemplate.executeWithoutResult(status -> {
                Instant finishedAt = Instant.now();
                ExperimentExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId).orElse(null);
                if (exec != null) {
                    exec.finish(
                            commitStatus,
                            commitOutcome,
                            commitRepro,
                            commitRecov,
                            commitCleanup,
                            commitBefore != null ? writeJson(commitBefore) : null,
                            commitDuring != null ? writeJson(commitDuring) : null,
                            commitAfter != null ? writeJson(commitAfter) : null,
                            writeJson(delta),
                            commitEval != null ? writeJson(commitEval) : null,
                            writeJson(logs),
                            evidenceSummary,
                            commitErr,
                            commitOutcome == ExperimentOutcome.CANCELLED ? principal.userId() : null,
                            finishedAt
                    );
                    executionRepository.save(exec);
                }

                FailureScenario scenario = scenarioRepository.findByIdAndTenantId(scenarioId, tenantId).orElse(null);
                if (scenario != null) {
                    scenario.recordExecutionResult(executionId, version.getVersionNumber(), commitOutcome, finishedAt);
                    scenarioRepository.save(scenario);
                }

                auditService.record(
                        tenantId,
                        principal.userId(),
                        principal.email(),
                        "EXPERIMENT_EXECUTION_FINISHED",
                        "EXPERIMENT_EXECUTION",
                        executionId.toString(),
                        "status=" + commitStatus + ", outcome=" + commitOutcome + ", cleanupVerified=" + commitCleanup
                );
            });

            activeServiceExecutions.remove(serviceId, executionId);
            runningHandles.remove(executionId);
        }
    }

    private void persistProgress(
            UUID executionId,
            UUID tenantId,
            List<ExecutionLogEntry> logs,
            MetricSnapshotView before,
            MetricSnapshotView during
    ) {
        txTemplate.executeWithoutResult(status -> executionRepository.findByIdAndTenantId(executionId, tenantId).ifPresent(exec -> {
            exec.updateProgress(
                    writeJson(logs),
                    before != null ? writeJson(before) : exec.getBeforeMetricsJson(),
                    during != null ? writeJson(during) : exec.getDuringMetricsJson()
            );
            executionRepository.save(exec);
        }));
    }

    private String resolveIsolatedExecutionUrl(UUID tenantId, MonitoredService service, ExecuteScenarioRequest req) {
        String candidate = req != null && req.executionTargetBaseUrl() != null && !req.executionTargetBaseUrl().isBlank()
                ? req.executionTargetBaseUrl().trim()
                : extractOrigin(service.getHealthUrl());

        urlSecurityValidator.validateOutboundUrl(candidate);

        String lowerUrl = candidate.toLowerCase(Locale.ROOT);
        if (lowerUrl.contains("prod.") || lowerUrl.contains("production") || lowerUrl.contains("/prod")) {
            throw new BadRequestException("Destructive experiments are blocked on production URLs");
        }

        boolean explicitStagingOverride = req != null
                && req.executionTargetBaseUrl() != null
                && !req.executionTargetBaseUrl().isBlank();
        if (!explicitStagingOverride && service.getApplicationId() != null) {
            Application app = applicationRepository.findByIdAndTenantId(service.getApplicationId(), tenantId).orElse(null);
            if (app != null && !ExperimentFailureType.isIsolatedEnvironmentAllowed(app.getEnvironment())) {
                throw new BadRequestException(
                        "Service belongs to a " + app.getEnvironment()
                                + " application. Provide an explicit isolated staging/sandbox executionTargetBaseUrl.");
            }
        }
        return candidate;
    }

    private static String extractOrigin(String fullUrl) {
        URI uri = URI.create(fullUrl);
        int port = uri.getPort();
        return uri.getScheme() + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
    }

    private static String normalizeAndValidateEnvironment(String env) {
        if (!ExperimentFailureType.isIsolatedEnvironmentAllowed(env)) {
            throw new BadRequestException(
                    "Target environment '" + env + "' is not allowed for fault experiments. Use STAGING, SANDBOX, DEMO, or DEVELOPMENT.");
        }
        return env.trim().toUpperCase(Locale.ROOT);
    }

    private FaultParametersSpec normalizeFaultParams(
            ExperimentFailureType type,
            FaultParametersSpec req,
            MonitoredService service
    ) {
        String defaultComp = (req != null && req.targetComponent() != null && !req.targetComponent().isBlank())
                ? req.targetComponent().trim()
                : scenarioGenerator.defaultFaultParameters(type, inferCompFromService(service)).targetComponent();
        FaultParametersSpec base = scenarioGenerator.defaultFaultParameters(type, defaultComp);
        if (req == null) {
            return base;
        }
        return new FaultParametersSpec(
                req.latencyMs() != null ? req.latencyMs() : base.latencyMs(),
                req.http500Rate() != null ? req.http500Rate() : base.http500Rate(),
                req.paymentTimeout() != null ? req.paymentTimeout() : base.paymentTimeout(),
                req.dbPoolExhaustion() != null ? req.dbPoolExhaustion() : base.dbPoolExhaustion(),
                req.queueBacklog() != null ? req.queueBacklog() : base.queueBacklog(),
                req.faultDurationSeconds() > 0 ? Math.min(60, req.faultDurationSeconds()) : base.faultDurationSeconds(),
                req.probeRequests() > 0 ? Math.min(25, req.probeRequests()) : base.probeRequests(),
                defaultComp
        );
    }

    private ResourceLimitsSpec normalizeResourceLimits(ResourceLimitsSpec req, ExperimentFailureType type) {
        if (req == null) {
            return scenarioGenerator.defaultResourceLimits(type);
        }
        return new ResourceLimitsSpec(
                Math.max(1, Math.min(5, req.maxConcurrentProbes())),
                Math.max(1, Math.min(25, req.maxProbeRequests())),
                Math.max(0, Math.min(10000, req.maxLatencyInjectedMs())),
                Math.max(0.0, Math.min(1.0, req.maxFaultRate())),
                Math.max(1, Math.min(100, req.cpuBudgetPct())),
                Math.max(64, Math.min(2048, req.memoryLimitMb()))
        );
    }

    private static String inferCompFromService(MonitoredService service) {
        String text = (service.getServiceKey() + " " + service.getName() + " " + service.getHealthUrl()).toLowerCase(Locale.ROOT);
        for (String c : List.of("payment-service", "order-service", "inventory-service", "database", "background-worker")) {
            if (text.contains(c) || text.contains(c.replace("-service", ""))) {
                return c;
            }
        }
        return "order-service";
    }

    private String buildEvidenceSummary(
            FailureScenarioVersion version,
            ExperimentOutcome outcome,
            MetricsDeltaView delta,
            CriteriaEvaluationView eval
    ) {
        if (eval != null) {
            return eval.summary()
                    + " ErrorDelta=" + delta.errorRateDeltaPct() + "%"
                    + ", LatencyDelta=" + delta.latencyDeltaMs() + "ms"
                    + ", PostCleanupErr=" + delta.postCleanupErrorRatePct() + "%.";
        }
        return "Experiment " + version.getFailureType() + " v" + version.getVersionNumber()
                + " ended with outcome " + outcome + ".";
    }

    private FailureScenarioView toScenarioView(
            FailureScenario s,
            MonitoredService service,
            List<FailureScenarioVersion> versions
    ) {
        List<FailureScenarioVersionView> versionViews = versions.stream()
                .map(this::toVersionView)
                .toList();
        FailureScenarioVersionView current = versionViews.isEmpty() ? null : versionViews.get(0);
        return new FailureScenarioView(
                s.getId(),
                s.getTenantId(),
                s.getSourceIncidentId(),
                s.getTargetServiceId(),
                service != null ? service.getName() : "Unknown Service",
                s.getTitle(),
                s.getFailureType(),
                s.getTargetEnvironment(),
                s.getStatus(),
                s.getLatestVersion(),
                s.getVerifiedVersion(),
                s.getVerifiedAt(),
                s.getLastExecutionId(),
                s.getLastOutcome(),
                s.getFailureSignature(),
                readUuidList(s.getHistoricalIncidentIdsJson()),
                s.getClonedFromScenarioId(),
                s.getReuseCount(),
                s.getReviewedById(),
                s.getReviewedAt(),
                s.getReviewComment(),
                s.getCreatedAt(),
                s.getUpdatedAt(),
                current,
                versionViews
        );
    }

    private FailureScenarioVersionView toVersionView(FailureScenarioVersion v) {
        return new FailureScenarioVersionView(
                v.getId(),
                v.getScenarioId(),
                v.getVersionNumber(),
                v.getTitle(),
                v.getDescription(),
                v.getTargetServiceId(),
                v.getTargetEnvironment(),
                v.getFailureType(),
                v.getAllowlistedAction(),
                readJson(v.getPreconditionsJson(), PreconditionsSpec.class),
                readJson(v.getFaultParametersJson(), FaultParametersSpec.class),
                v.getExpectedSystemBehaviour(),
                v.getExpectedRecoveryBehaviour(),
                readJson(v.getResourceLimitsJson(), ResourceLimitsSpec.class),
                v.getTimeoutSeconds(),
                v.getCleanupProcedure(),
                readJson(v.getVerificationCriteriaJson(), VerificationCriteriaSpec.class),
                readList(v.getSelectedMetricsJson(), new TypeReference<>() {}),
                readList(v.getSelectedEventsJson(), new TypeReference<>() {}),
                readUuidList(v.getHistoricalIncidentIdsJson()),
                v.getFailureSignature(),
                v.getGenerationSource(),
                v.getChangeSummary(),
                v.getCreatedById(),
                v.getCreatedAt()
        );
    }

    private ExperimentExecutionView toExecutionView(
            ExperimentExecution e,
            String scenarioTitle,
            String serviceName
    ) {
        return new ExperimentExecutionView(
                e.getId(),
                e.getTenantId(),
                e.getScenarioId(),
                scenarioTitle,
                e.getScenarioVersionId(),
                e.getVersionNumber(),
                e.getTargetServiceId(),
                serviceName,
                e.getTargetEnvironment(),
                e.getTargetBaseUrl(),
                e.getFailureType(),
                e.getStatus(),
                e.getOutcome(),
                e.isFailureReproduced(),
                e.isRecoveryVerified(),
                e.isCleanupVerified(),
                e.getStartedById(),
                e.getCancelledById(),
                e.getStartedAt(),
                e.getCompletedAt(),
                e.getDurationMs(),
                e.getBeforeMetricsJson() != null ? readJson(e.getBeforeMetricsJson(), MetricSnapshotView.class) : null,
                e.getDuringMetricsJson() != null ? readJson(e.getDuringMetricsJson(), MetricSnapshotView.class) : null,
                e.getAfterMetricsJson() != null ? readJson(e.getAfterMetricsJson(), MetricSnapshotView.class) : null,
                e.getMetricsDeltaJson() != null ? readJson(e.getMetricsDeltaJson(), MetricsDeltaView.class) : null,
                e.getCriteriaEvaluationJson() != null ? readJson(e.getCriteriaEvaluationJson(), CriteriaEvaluationView.class) : null,
                readList(e.getExecutionLogsJson(), new TypeReference<>() {}),
                e.getEvidenceSummary(),
                e.getErrorMessage()
        );
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON serialization error: " + ex.getMessage(), ex);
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

    private List<UUID> readUuidList(String json) {
        return readList(json, new TypeReference<>() {});
    }
}
