package com.liveops.modules.remediation;

import com.liveops.domain.*;
import com.liveops.modules.applications.Application;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.RegressionDtos.MetricSnapshotView;
import com.liveops.modules.remediation.RemediationDtos.*;
import com.liveops.repository.*;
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
public class SafeRemediationService {

    private final RemediationExecutionRepository executionRepository;
    private final RunbookRepository runbookRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final ApplicationRepository applicationRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository incidentEventRepository;
    private final NotificationLogRepository notificationLogRepository;
    private final AllowlistedRemediationExecutor remediationExecutor;
    private final UrlSecurityValidator urlSecurityValidator;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService timeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "liveops-remediation-timeout");
        t.setDaemon(true);
        return t;
    });

    private final ConcurrentHashMap<UUID, UUID> activeServiceRemediations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, RunningHandle> runningHandles = new ConcurrentHashMap<>();

    private record RunningHandle(AtomicBoolean cancelled, AtomicBoolean timedOut, Future<?> future) {}

    public SafeRemediationService(
            RemediationExecutionRepository executionRepository,
            RunbookRepository runbookRepository,
            MonitoredServiceRepository serviceRepository,
            ApplicationRepository applicationRepository,
            IncidentRepository incidentRepository,
            IncidentEventRepository incidentEventRepository,
            NotificationLogRepository notificationLogRepository,
            AllowlistedRemediationExecutor remediationExecutor,
            UrlSecurityValidator urlSecurityValidator,
            AuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager txManager
    ) {
        this.executionRepository = executionRepository;
        this.runbookRepository = runbookRepository;
        this.serviceRepository = serviceRepository;
        this.applicationRepository = applicationRepository;
        this.incidentRepository = incidentRepository;
        this.incidentEventRepository = incidentEventRepository;
        this.notificationLogRepository = notificationLogRepository;
        this.remediationExecutor = remediationExecutor;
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

    public List<AllowlistedActionCatalogItem> getActionCatalog() {
        return Arrays.stream(RemediationActionType.values())
                .map(t -> new AllowlistedActionCatalogItem(
                        t,
                        t.getDisplayName(),
                        t.isRiskyByDefault(),
                        t.isRollbackSupported(),
                        t.isSafeToRetry(),
                        t.getDescription(),
                        t.getInputSchema()
                ))
                .toList();
    }

    @Transactional
    public Map<String, Object> configureRunbook(
            LiveOpsPrincipal principal,
            UUID runbookId,
            ConfigureRunbookRemediationRequest req
    ) {
        UUID tenantId = principal.tenantId();
        Runbook runbook = runbookRepository.findByIdAndTenantId(runbookId, tenantId)
                .orElseThrow(() -> new NotFoundException("Runbook not found"));

        Map<String, Object> normalizedDefaults = req.defaultParameters() != null
                ? validateAndNormalizeParameters(req.actionType(), "order-service", req.defaultParameters())
                : Map.of();

        runbook.configureRemediation(
                req.actionType().name(),
                writeJson(req.actionType().getInputSchema()),
                writeJson(normalizedDefaults),
                Boolean.TRUE.equals(req.requiresApproval()) || req.actionType().isRiskyByDefault(),
                req.timeoutSeconds() != null ? req.timeoutSeconds() : 30,
                req.maxRetries() != null ? req.maxRetries() : 1,
                req.rollbackActionType(),
                Boolean.TRUE.equals(req.allowProduction())
        );
        runbookRepository.save(runbook);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "RUNBOOK_REMEDIATION_CONFIGURED",
                "RUNBOOK",
                runbookId.toString(),
                "actionType=" + req.actionType() + ", requiresApproval=" + runbook.isRequiresApproval()
        );

        return Map.of(
                "runbookId", runbook.getId(),
                "actionType", runbook.getActionType(),
                "requiresApproval", runbook.isRequiresApproval(),
                "timeoutSeconds", runbook.getTimeoutSeconds(),
                "maxRetries", runbook.getMaxRetries(),
                "inputSchema", req.actionType().getInputSchema(),
                "defaultParameters", normalizedDefaults
        );
    }

    public RemediationExecutionView requestRemediation(
            LiveOpsPrincipal principal,
            RequestRemediationRequest req
    ) {
        UUID tenantId = principal.tenantId();
        MonitoredService service = serviceRepository.findByIdAndTenantId(req.serviceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target monitored service not found"));

        Runbook runbook = null;
        if (req.runbookId() != null) {
            runbook = runbookRepository.findByIdAndTenantId(req.runbookId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Runbook not found"));
        }
        if (req.incidentId() != null) {
            incidentRepository.findByIdAndTenantId(req.incidentId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Incident not found"));
        }

        String component = resolveComponent(req.targetComponent(), req.actionType(), service);
        Map<String, Object> params = validateAndNormalizeParameters(req.actionType(), component, req.inputParameters());
        String targetBaseUrl = resolveSafeTargetBaseUrl(tenantId, service, req.actionType(), req.targetBaseUrl());

        boolean requiresApproval = req.actionType().isRiskyByDefault()
                || (runbook != null && runbook.isRequiresApproval())
                || Boolean.TRUE.equals(req.requiresApprovalOverride());
        int timeoutSeconds = req.timeoutSeconds() != null
                ? Math.max(5, Math.min(120, req.timeoutSeconds()))
                : (runbook != null ? runbook.getTimeoutSeconds() : 30);
        int maxRetries = req.maxRetries() != null
                ? Math.max(0, Math.min(3, req.maxRetries()))
                : (runbook != null ? runbook.getMaxRetries() : (req.actionType().isSafeToRetry() ? 1 : 0));
        if (!req.actionType().isSafeToRetry() && maxRetries > 0 && req.maxRetries() == null) {
            maxRetries = 0;
        }

        UUID executionId = UUID.randomUUID();
        Instant now = Instant.now();
        RemediationStatus initialStatus = requiresApproval
                ? RemediationStatus.PENDING_APPROVAL
                : RemediationStatus.APPROVED;

        List<RemediationLogEntry> logs = new ArrayList<>();
        logs.add(new RemediationLogEntry(
                now,
                "REQUEST",
                "INFO",
                "Requested allowlisted action " + req.actionType().name()
                        + " on component '" + component + "' by " + principal.email()
                        + (requiresApproval ? " (awaiting approval)" : " (pre-authorized non-risky action)")
        ));

        final UUID runbookId = runbook != null ? runbook.getId() : null;
        final String runbookTitle = runbook != null ? runbook.getTitle() : null;
        final int finalMaxRetries = maxRetries;

        RemediationExecution saved = txTemplate.execute(status -> {
            RemediationExecution entity = new RemediationExecution(
                    executionId,
                    tenantId,
                    runbookId,
                    req.incidentId(),
                    service.getId(),
                    req.actionType(),
                    component,
                    targetBaseUrl,
                    writeJson(params),
                    requiresApproval,
                    initialStatus,
                    principal.userId(),
                    principal.email(),
                    finalMaxRetries,
                    timeoutSeconds,
                    req.actionType().isRollbackSupported(),
                    writeJson(logs),
                    now
            );
            return executionRepository.save(entity);
        });

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REMEDIATION_REQUESTED",
                "REMEDIATION_EXECUTION",
                executionId.toString(),
                "action=" + req.actionType() + ", service=" + service.getName() + ", requiresApproval=" + requiresApproval
        );

        if (!requiresApproval && Boolean.TRUE.equals(req.executeImmediatelyIfApproved())) {
            return startExecution(principal, executionId);
        }
        return toView(saved, service.getName(), runbookTitle);
    }

    public RemediationExecutionView approve(
            LiveOpsPrincipal principal,
            UUID executionId,
            RemediationApprovalRequest req
    ) {
        UUID tenantId = principal.tenantId();
        RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));

        if (exec.getStatus() != RemediationStatus.PENDING_APPROVAL) {
            throw new BadRequestException("Only PENDING_APPROVAL remediations can be approved (status=" + exec.getStatus() + ")");
        }

        Instant now = Instant.now();
        List<RemediationLogEntry> logs = new ArrayList<>(readList(exec.getExecutionLogsJson(), new TypeReference<>() {}));
        logs.add(new RemediationLogEntry(
                now,
                "APPROVAL",
                "INFO",
                "Approved by " + principal.email() + (req != null && req.comment() != null ? ": " + req.comment() : "")
        ));

        txTemplate.executeWithoutResult(status -> {
            RemediationExecution locked = executionRepository.findByIdAndTenantId(executionId, tenantId).orElseThrow();
            if (locked.getStatus() != RemediationStatus.PENDING_APPROVAL) {
                throw new BadRequestException("Only PENDING_APPROVAL remediations can be approved (status=" + locked.getStatus() + ")");
            }
            locked.approve(principal.userId(), principal.email(), req != null ? req.comment() : null, now);
            locked.updateProgress(locked.getAttemptCount(), locked.getBeforeHealthJson(), writeJson(logs));
            executionRepository.save(locked);
        });

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REMEDIATION_APPROVED",
                "REMEDIATION_EXECUTION",
                executionId.toString(),
                "Approved action=" + exec.getActionType()
        );

        if (req != null && Boolean.TRUE.equals(req.executeAfterApproval())) {
            return startExecution(principal, executionId);
        }
        return getExecution(tenantId, executionId);
    }

    @Transactional
    public RemediationExecutionView reject(
            LiveOpsPrincipal principal,
            UUID executionId,
            RemediationApprovalRequest req
    ) {
        UUID tenantId = principal.tenantId();
        RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));
        if (exec.getStatus() != RemediationStatus.PENDING_APPROVAL) {
            throw new BadRequestException("Only PENDING_APPROVAL remediations can be rejected");
        }

        Instant now = Instant.now();
        List<RemediationLogEntry> logs = new ArrayList<>(readList(exec.getExecutionLogsJson(), new TypeReference<>() {}));
        logs.add(new RemediationLogEntry(now, "APPROVAL", "WARN",
                "Rejected by " + principal.email() + (req != null && req.comment() != null ? ": " + req.comment() : "")));
        exec.reject(principal.userId(), principal.email(), req != null ? req.comment() : null, now);
        exec.updateProgress(0, null, writeJson(logs));
        executionRepository.save(exec);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REMEDIATION_REJECTED",
                "REMEDIATION_EXECUTION",
                executionId.toString(),
                "Rejected by " + principal.email()
        );
        return getExecution(tenantId, executionId);
    }

    public RemediationExecutionView startExecution(LiveOpsPrincipal principal, UUID executionId) {
        UUID tenantId = principal.tenantId();
        RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));

        if (exec.getStatus() != RemediationStatus.APPROVED) {
            throw new BadRequestException(
                    "Explicit approval is required before executing remediation (current status: " + exec.getStatus() + ")");
        }

        UUID existingActive = activeServiceRemediations.putIfAbsent(exec.getServiceId(), executionId);
        if (existingActive != null) {
            throw new ConflictException(
                    "Another remediation execution (" + existingActive + ") is already running on this service");
        }

        try {
            Instant startedAt = Instant.now();
            List<RemediationLogEntry> logs = new ArrayList<>(readList(exec.getExecutionLogsJson(), new TypeReference<>() {}));
            logs.add(new RemediationLogEntry(
                    startedAt,
                    "START",
                    "INFO",
                    "Starting safe remediation execution [" + exec.getActionType()
                            + "] (timeout=" + exec.getTimeoutSeconds() + "s, maxRetries=" + exec.getMaxRetries() + ")"
            ));

            txTemplate.executeWithoutResult(status -> {
                RemediationExecution locked = executionRepository.findByIdAndTenantId(executionId, tenantId).orElseThrow();
                locked.markRunning(startedAt, writeJson(logs));
                executionRepository.save(locked);
            });

            auditService.record(
                    tenantId,
                    principal.userId(),
                    principal.email(),
                    "REMEDIATION_STARTED",
                    "REMEDIATION_EXECUTION",
                    executionId.toString(),
                    "action=" + exec.getActionType() + ", target=" + exec.getTargetBaseUrl()
            );

            AtomicBoolean cancelled = new AtomicBoolean(false);
            AtomicBoolean timedOut = new AtomicBoolean(false);

            Future<?> future = executorService.submit(() -> runRemediationAsync(
                    executionId,
                    tenantId,
                    exec.getServiceId(),
                    exec.getIncidentId(),
                    exec.getRunbookId(),
                    exec.getActionType(),
                    exec.getTargetComponent(),
                    exec.getTargetBaseUrl(),
                    readMap(exec.getInputParametersJson()),
                    exec.getMaxRetries(),
                    exec.getTimeoutSeconds(),
                    principal,
                    logs,
                    cancelled,
                    timedOut
            ));

            runningHandles.put(executionId, new RunningHandle(cancelled, timedOut, future));

            timeoutScheduler.schedule(() -> {
                RunningHandle h = runningHandles.get(executionId);
                if (h != null && !h.future().isDone()) {
                    timedOut.set(true);
                    cancelled.set(true);
                    h.future().cancel(true);
                }
            }, Math.max(5, Math.min(120, exec.getTimeoutSeconds())), TimeUnit.SECONDS);

            return getExecution(tenantId, executionId);
        } catch (RuntimeException ex) {
            activeServiceRemediations.remove(exec.getServiceId(), executionId);
            runningHandles.remove(executionId);
            throw ex;
        }
    }

    public RemediationExecutionView cancelExecution(LiveOpsPrincipal principal, UUID executionId) {
        UUID tenantId = principal.tenantId();
        RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));
        if (exec.getStatus() == RemediationStatus.RUNNING) {
            RunningHandle h = runningHandles.get(executionId);
            if (h != null) {
                h.cancelled().set(true);
                h.future().cancel(true);
            }
            auditService.record(
                    tenantId,
                    principal.userId(),
                    principal.email(),
                    "REMEDIATION_CANCELLED",
                    "REMEDIATION_EXECUTION",
                    executionId.toString(),
                    "Cancellation requested by " + principal.email()
            );
        }
        return getExecution(tenantId, executionId);
    }

    @Transactional
    public RemediationExecutionView rollback(LiveOpsPrincipal principal, UUID executionId) {
        UUID tenantId = principal.tenantId();
        RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));
        if (!exec.isRollbackSupported()) {
            throw new BadRequestException("Action " + exec.getActionType() + " does not support automated rollback");
        }
        if (exec.isRollbackExecuted()) {
            throw new BadRequestException("Rollback has already been executed for this remediation");
        }
        if (exec.getStatus() != RemediationStatus.COMPLETED && exec.getStatus() != RemediationStatus.FAILED) {
            throw new BadRequestException("Rollback is only permitted after execution completes or fails (status=" + exec.getStatus() + ")");
        }

        Map<String, Object> savedRollback = readMap(exec.getRollbackStateJson());
        String rollbackAction = switch (exec.getActionType()) {
            case PAUSE_CONTROLLED_WORKER -> "RESUME_WORKER";
            case SCALE_DEMO_WORKER -> "SCALE_DEMO_WORKER";
            case SIMULATED_ROLLBACK -> "SIMULATED_ROLLBACK";
            default -> "DIAGNOSTIC_HEALTH_CHECK";
        };
        Map<String, Object> rollbackParams = new LinkedHashMap<>();
        if (savedRollback != null) {
            if (savedRollback.containsKey("targetReplicas")) {
                rollbackParams.put("targetReplicas", savedRollback.get("targetReplicas"));
            }
            if (savedRollback.containsKey("targetReleaseVersion")) {
                rollbackParams.put("targetReleaseVersion", savedRollback.get("targetReleaseVersion"));
            }
        }

        var cmdRes = remediationExecutor.executeAllowlistedAction(
                exec.getTargetBaseUrl(),
                rollbackAction,
                exec.getTargetComponent(),
                rollbackParams,
                10
        );
        MetricSnapshotView afterRollbackHealth = remediationExecutor.probeHealth(
                exec.getTargetBaseUrl(), exec.getTargetComponent(), () -> false);

        List<RemediationLogEntry> logs = new ArrayList<>(readList(exec.getExecutionLogsJson(), new TypeReference<>() {}));
        logs.add(new RemediationLogEntry(
                Instant.now(),
                "ROLLBACK",
                cmdRes.commandSucceeded() ? "INFO" : "ERROR",
                "Executed rollback [" + rollbackAction + "]: " + cmdRes.message()
                        + " | Post-rollback health=" + afterRollbackHealth.healthHttpStatus()
        ));

        String summary = "Rolled back via " + rollbackAction + " (healthy=" + afterRollbackHealth.healthy() + ")";
        exec.markRolledBack(writeJson(afterRollbackHealth), writeJson(logs), summary);
        executionRepository.save(exec);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "REMEDIATION_ROLLED_BACK",
                "REMEDIATION_EXECUTION",
                executionId.toString(),
                summary
        );
        return getExecution(tenantId, executionId);
    }

    @Transactional(readOnly = true)
    public List<RemediationExecutionView> listExecutions(UUID tenantId, UUID incidentId, UUID serviceId, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        List<RemediationExecution> list = incidentId != null
                ? executionRepository.findByTenantIdAndIncidentIdOrderByCreatedAtDesc(tenantId, incidentId, PageRequest.of(0, safeLimit))
                : (serviceId != null
                ? executionRepository.findByTenantIdAndServiceIdOrderByCreatedAtDesc(tenantId, serviceId, PageRequest.of(0, safeLimit))
                : executionRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(0, safeLimit)));

        Map<UUID, String> serviceNames = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).forEach(s -> serviceNames.put(s.getId(), s.getName()));
        Map<UUID, String> runbookTitles = new HashMap<>();
        runbookRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).forEach(r -> runbookTitles.put(r.getId(), r.getTitle()));

        return list.stream()
                .map(e -> toView(
                        e,
                        serviceNames.getOrDefault(e.getServiceId(), "Service"),
                        e.getRunbookId() != null ? runbookTitles.get(e.getRunbookId()) : null
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public RemediationExecutionView getExecution(UUID tenantId, UUID executionId) {
        RemediationExecution e = executionRepository.findByIdAndTenantId(executionId, tenantId)
                .orElseThrow(() -> new NotFoundException("Remediation execution not found"));
        String svcName = serviceRepository.findByIdAndTenantId(e.getServiceId(), tenantId)
                .map(MonitoredService::getName).orElse("Service");
        String rbTitle = e.getRunbookId() != null
                ? runbookRepository.findByIdAndTenantId(e.getRunbookId(), tenantId).map(Runbook::getTitle).orElse(null)
                : null;
        return toView(e, svcName, rbTitle);
    }

    @Transactional(readOnly = true)
    public RemediationStatsSummaryView getStats(UUID tenantId) {
        List<RemediationExecution> all = executionRepository.findByTenantIdOrderByCreatedAtDesc(
                tenantId, PageRequest.of(0, 500));

        long pending = all.stream().filter(e -> e.getStatus() == RemediationStatus.PENDING_APPROVAL).count();
        long completedVerified = all.stream().filter(e -> e.getStatus() == RemediationStatus.COMPLETED && e.isRecoveryVerified()).count();
        long failedOrTimedOut = all.stream().filter(e -> e.getStatus() == RemediationStatus.FAILED || e.getStatus() == RemediationStatus.TIMED_OUT).count();
        long rolledBack = all.stream().filter(RemediationExecution::isRollbackExecuted).count();

        long finishedCount = completedVerified + failedOrTimedOut;
        Double overallRate = finishedCount > 0 ? Math.round(((completedVerified * 100.0) / finishedCount) * 100.0) / 100.0 : null;

        List<ActionSuccessStat> byAction = Arrays.stream(RemediationActionType.values())
                .map(type -> {
                    List<RemediationExecution> scoped = all.stream().filter(e -> e.getActionType() == type).toList();
                    long comp = scoped.stream().filter(e -> e.getStatus() == RemediationStatus.COMPLETED && e.isRecoveryVerified()).count();
                    long fail = scoped.stream().filter(e -> e.getStatus() == RemediationStatus.FAILED).count();
                    long to = scoped.stream().filter(e -> e.getStatus() == RemediationStatus.TIMED_OUT).count();
                    long canc = scoped.stream().filter(e -> e.getStatus() == RemediationStatus.CANCELLED).count();
                    long rb = scoped.stream().filter(RemediationExecution::isRollbackExecuted).count();
                    long denom = comp + fail + to;
                    Double rate = denom > 0 ? Math.round(((comp * 100.0) / denom) * 100.0) / 100.0 : null;
                    return new ActionSuccessStat(type, scoped.size(), comp, fail, to, canc, rb, rate);
                })
                .toList();

        return new RemediationStatsSummaryView(
                all.size(), pending, completedVerified, failedOrTimedOut, rolledBack, overallRate, byAction);
    }

    private void runRemediationAsync(
            UUID executionId,
            UUID tenantId,
            UUID serviceId,
            UUID incidentId,
            UUID runbookId,
            RemediationActionType actionType,
            String component,
            String targetBaseUrl,
            Map<String, Object> parameters,
            int maxRetries,
            int timeoutSeconds,
            LiveOpsPrincipal actor,
            List<RemediationLogEntry> logs,
            AtomicBoolean cancelled,
            AtomicBoolean timedOut
    ) {
        MetricSnapshotView beforeHealth = null;
        MetricSnapshotView afterHealth = null;
        boolean cmdSucceeded = false;
        boolean recoveryVerified = false;
        Map<String, Object> rollbackState = null;
        int attempts = 0;
        String errorMessage = null;
        RemediationStatus finalStatus = RemediationStatus.FAILED;

        try {
            // 1. Before-action health check
            logs.add(new RemediationLogEntry(Instant.now(), "BEFORE_HEALTH", "INFO",
                    "Capturing pre-remediation health state on " + component));
            beforeHealth = remediationExecutor.probeHealth(targetBaseUrl, component, cancelled::get);
            persistProgress(executionId, tenantId, attempts, beforeHealth, logs);

            if (cancelled.get()) {
                throw new InterruptedException("Cancelled before action execution");
            }

            // 2. Allowlisted action execution with bounded safe retries
            int maxAttempts = 1 + Math.max(0, Math.min(3, maxRetries));
            int perCallTimeout = Math.max(2, Math.min(15, timeoutSeconds / Math.max(1, maxAttempts)));

            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Execution cancelled");
                }
                attempts = attempt;
                logs.add(new RemediationLogEntry(Instant.now(), "EXECUTE", "INFO",
                        "Attempt " + attempt + "/" + maxAttempts + ": invoking allowlisted handler " + actionType.name()));
                var res = remediationExecutor.executeAllowlistedAction(
                        targetBaseUrl, actionType.name(), component, parameters, perCallTimeout);

                if (res.commandSucceeded()) {
                    cmdSucceeded = true;
                    rollbackState = res.rollbackState();
                    logs.add(new RemediationLogEntry(Instant.now(), "EXECUTE", "INFO",
                            "Handler succeeded (HTTP " + res.httpStatus() + "): " + res.message()));
                    break;
                }

                errorMessage = res.message();
                logs.add(new RemediationLogEntry(Instant.now(), "EXECUTE", "WARN",
                        "Attempt " + attempt + " failed (HTTP " + res.httpStatus() + "): " + res.message()));
                if (attempt < maxAttempts && !cancelled.get()) {
                    Thread.sleep(200);
                }
            }

            if (cancelled.get()) {
                throw new InterruptedException("Execution cancelled");
            }

            // 3. Independent recovery verification (command 200 OK alone does NOT guarantee recovery!)
            if (cmdSucceeded) {
                logs.add(new RemediationLogEntry(Instant.now(), "VERIFY_RECOVERY", "INFO",
                        "Independently verifying actual post-remediation service health..."));
                afterHealth = remediationExecutor.probeHealth(targetBaseUrl, component, cancelled::get);
                boolean faultsCleared = actionType == RemediationActionType.PAUSE_CONTROLLED_WORKER
                        || actionType == RemediationActionType.DIAGNOSTIC_HEALTH_CHECK
                        || afterHealth.activeFaults() == null
                        || afterHealth.activeFaults().isEmpty();
                recoveryVerified = afterHealth.healthy() && afterHealth.errorRatePct() <= 5.0 && faultsCleared;

                if (recoveryVerified) {
                    finalStatus = RemediationStatus.COMPLETED;
                    errorMessage = null;
                    logs.add(new RemediationLogEntry(Instant.now(), "VERIFY_RECOVERY", "INFO",
                            "Recovery verified: HTTP " + afterHealth.healthHttpStatus()
                                    + ", errorRate=" + afterHealth.errorRatePct()
                                    + "%, latency=" + afterHealth.avgLatencyMs() + "ms"));
                } else {
                    finalStatus = RemediationStatus.FAILED;
                    errorMessage = "Command succeeded, but service health recovery verification failed (HTTP "
                            + afterHealth.healthHttpStatus()
                            + ", errorRate=" + afterHealth.errorRatePct()
                            + "%, activeFaults=" + afterHealth.activeFaults() + ")";
                    logs.add(new RemediationLogEntry(Instant.now(), "VERIFY_RECOVERY", "ERROR", errorMessage));
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (timedOut.get()) {
                finalStatus = RemediationStatus.TIMED_OUT;
                errorMessage = "Remediation execution exceeded hard timeout (" + timeoutSeconds + "s)";
            } else {
                finalStatus = RemediationStatus.CANCELLED;
                errorMessage = "Remediation cancelled by operator";
            }
            logs.add(new RemediationLogEntry(Instant.now(), "CONTROL", "WARN", errorMessage));
        } catch (Exception ex) {
            finalStatus = RemediationStatus.FAILED;
            errorMessage = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            logs.add(new RemediationLogEntry(Instant.now(), "ERROR", "ERROR", errorMessage));
        } finally {
            runningHandles.remove(executionId);
            boolean wasInterrupted = Thread.interrupted();
            if (afterHealth == null && !wasInterrupted && !timedOut.get() && !cancelled.get()) {
                afterHealth = remediationExecutor.probeHealth(targetBaseUrl, component, () -> false);
            }

            final RemediationStatus commitStatus = (finalStatus == RemediationStatus.COMPLETED && recoveryVerified)
                    ? RemediationStatus.COMPLETED
                    : (timedOut.get() ? RemediationStatus.TIMED_OUT
                            : (cancelled.get() ? RemediationStatus.CANCELLED : finalStatus));
            final int commitAttempts = attempts;
            final boolean commitCmdOk = cmdSucceeded;
            final boolean commitRecovOk = recoveryVerified;
            final Map<String, Object> commitRbState = rollbackState;
            final MetricSnapshotView commitBefore = beforeHealth;
            final MetricSnapshotView commitAfter = afterHealth;
            final String commitErr = errorMessage;
            final String commitSummary = buildResultSummary(actionType, commitStatus, commitCmdOk, commitRecovOk, commitAttempts, commitErr);

            txTemplate.executeWithoutResult(status -> {
                Instant completedAt = Instant.now();
                RemediationExecution exec = executionRepository.findByIdAndTenantId(executionId, tenantId).orElse(null);
                if (exec != null) {
                    exec.finish(
                            commitStatus,
                            commitAttempts,
                            commitCmdOk,
                            commitRecovOk,
                            commitRbState != null ? writeJson(commitRbState) : null,
                            commitBefore != null ? writeJson(commitBefore) : null,
                            commitAfter != null ? writeJson(commitAfter) : null,
                            writeJson(logs),
                            commitSummary,
                            commitErr,
                            completedAt
                    );
                    executionRepository.save(exec);
                }

                if (incidentId != null) {
                    incidentEventRepository.save(new IncidentEvent(
                            UUID.randomUUID(),
                            tenantId,
                            incidentId,
                            actor.userId(),
                            actor.fullName(),
                            IncidentEventType.NOTE_ADDED,
                            "[Safe Remediation · " + actionType.name() + "] " + commitSummary,
                            completedAt
                    ));
                    notificationLogRepository.save(new NotificationLog(
                            UUID.randomUUID(),
                            tenantId,
                            incidentId,
                            "REMEDIATION",
                            targetBaseUrl,
                            commitRecovOk ? "EXECUTED" : "FAILED",
                            commitSummary,
                            completedAt
                    ));
                }

                auditService.record(
                        tenantId,
                        actor.userId(),
                        actor.email(),
                        commitRecovOk ? "REMEDIATION_COMPLETED" : "REMEDIATION_FAILED",
                        "REMEDIATION_EXECUTION",
                        executionId.toString(),
                        commitSummary
                );
            });

            activeServiceRemediations.remove(serviceId, executionId);
            runningHandles.remove(executionId);
        }
    }

    private void persistProgress(
            UUID executionId,
            UUID tenantId,
            int attemptCount,
            MetricSnapshotView before,
            List<RemediationLogEntry> logs
    ) {
        txTemplate.executeWithoutResult(status -> executionRepository.findByIdAndTenantId(executionId, tenantId).ifPresent(exec -> {
            exec.updateProgress(
                    attemptCount,
                    before != null ? writeJson(before) : exec.getBeforeHealthJson(),
                    writeJson(logs)
            );
            executionRepository.save(exec);
        }));
    }

    private Map<String, Object> validateAndNormalizeParameters(
            RemediationActionType type,
            String component,
            Map<String, Object> raw
    ) {
        Map<String, Object> input = raw != null ? raw : Map.of();
        Map<String, Object> normalized = new LinkedHashMap<>();

        switch (type) {
            case RESTART_DEMO_SERVICE -> {
                if (!RemediationActionType.allowedComponents().contains(component)) {
                    throw new BadRequestException("Unsupported targetComponent: " + component);
                }
                int drain = asBoundedInt(input.get("drainSeconds"), 1, 0, 10, "drainSeconds");
                normalized.put("targetComponent", component);
                normalized.put("drainSeconds", drain);
            }
            case PAUSE_CONTROLLED_WORKER -> {
                int pause = asBoundedInt(input.get("maxPauseSeconds"), 15, 1, 60, "maxPauseSeconds");
                normalized.put("targetComponent", "background-worker");
                normalized.put("maxPauseSeconds", pause);
            }
            case CLEAR_CONTROLLED_TEST_QUEUE -> {
                int items = asBoundedInt(input.get("maxItemsToDrain"), 250, 1, 500, "maxItemsToDrain");
                normalized.put("targetComponent", "background-worker");
                normalized.put("maxItemsToDrain", items);
            }
            case SCALE_DEMO_WORKER -> {
                Object repRaw = input.get("targetReplicas");
                int replicas = repRaw == null
                        ? 2
                        : asBoundedInt(repRaw, 2, 1, 10, "targetReplicas");
                normalized.put("targetComponent", "background-worker");
                normalized.put("targetReplicas", replicas);
            }
            case SIMULATED_ROLLBACK -> {
                Object verRaw = input.get("targetReleaseVersion");
                String ver = verRaw != null ? verRaw.toString().trim() : "v1-stable";
                if (!ver.matches("^[a-zA-Z0-9._-]{1,40}$")) {
                    throw new BadRequestException("Invalid targetReleaseVersion format (alphanumeric . _ - max 40 chars)");
                }
                normalized.put("targetReleaseVersion", ver);
            }
            case DIAGNOSTIC_HEALTH_CHECK -> {
                if (!RemediationActionType.allowedComponents().contains(component)) {
                    throw new BadRequestException("Unsupported targetComponent: " + component);
                }
                normalized.put("targetComponent", component);
            }
        }
        return normalized;
    }

    private String resolveSafeTargetBaseUrl(
            UUID tenantId,
            MonitoredService service,
            RemediationActionType actionType,
            String explicitUrl
    ) {
        String candidate = explicitUrl != null && !explicitUrl.isBlank()
                ? explicitUrl.trim()
                : extractOrigin(service.getHealthUrl());
        urlSecurityValidator.validateOutboundUrl(candidate);

        if (actionType.isRiskyByDefault()) {
            String lower = candidate.toLowerCase(Locale.ROOT);
            if (lower.contains("prod.") || lower.contains("production") || lower.contains("/prod")) {
                throw new BadRequestException("Destructive remediation actions cannot target production URLs");
            }
            boolean explicitOverride = explicitUrl != null && !explicitUrl.isBlank();
            if (!explicitOverride && service.getApplicationId() != null) {
                Application app = applicationRepository.findByIdAndTenantId(service.getApplicationId(), tenantId).orElse(null);
                if (app != null && !ExperimentFailureType.isIsolatedEnvironmentAllowed(app.getEnvironment())) {
                    throw new BadRequestException(
                            "Service belongs to a " + app.getEnvironment()
                                    + " application. Provide a non-production staging/demo targetBaseUrl.");
                }
            }
        }
        return candidate;
    }

    private static String extractOrigin(String url) {
        URI uri = URI.create(url);
        int port = uri.getPort();
        return uri.getScheme() + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
    }

    private static String resolveComponent(String explicit, RemediationActionType type, MonitoredService service) {
        if (type == RemediationActionType.PAUSE_CONTROLLED_WORKER
                || type == RemediationActionType.CLEAR_CONTROLLED_TEST_QUEUE
                || type == RemediationActionType.SCALE_DEMO_WORKER) {
            return "background-worker";
        }
        if (explicit != null && !explicit.isBlank()) {
            return explicit.trim().toLowerCase(Locale.ROOT);
        }
        String text = (service.getServiceKey() + " " + service.getName() + " " + service.getHealthUrl()).toLowerCase(Locale.ROOT);
        for (String c : RemediationActionType.allowedComponents()) {
            if (text.contains(c) || text.contains(c.replace("-service", ""))) {
                return c;
            }
        }
        return "order-service";
    }

    private static int asBoundedInt(Object raw, int defaultVal, int min, int max, String fieldName) {
        if (raw == null) return defaultVal;
        int parsed;
        if (raw instanceof Number n) {
            parsed = n.intValue();
        } else {
            try {
                parsed = Integer.parseInt(raw.toString().trim());
            } catch (NumberFormatException ex) {
                throw new BadRequestException(fieldName + " must be an integer");
            }
        }
        if (parsed < min || parsed > max) {
            throw new BadRequestException(fieldName + " must be between " + min + " and " + max);
        }
        return parsed;
    }

    private static String buildResultSummary(
            RemediationActionType type,
            RemediationStatus status,
            boolean cmdOk,
            boolean recovOk,
            int attempts,
            String err
    ) {
        return switch (status) {
            case COMPLETED -> "Action " + type.name() + " succeeded after " + attempts + " attempt(s) and service recovery was verified healthy.";
            case TIMED_OUT -> "Action " + type.name() + " timed out after " + attempts + " attempt(s).";
            case CANCELLED -> "Action " + type.name() + " cancelled during execution.";
            default -> "Action " + type.name() + " failed (commandSucceeded=" + cmdOk + ", recoveryVerified=" + recovOk + "): " + (err != null ? err : "unknown");
        };
    }

    private RemediationExecutionView toView(RemediationExecution e, String serviceName, String runbookTitle) {
        return new RemediationExecutionView(
                e.getId(),
                e.getTenantId(),
                e.getRunbookId(),
                runbookTitle,
                e.getIncidentId(),
                e.getServiceId(),
                serviceName,
                e.getActionType(),
                e.getTargetComponent(),
                e.getTargetBaseUrl(),
                readMap(e.getInputParametersJson()),
                e.isRequiresApproval(),
                e.getStatus(),
                e.getRequestedById(),
                e.getRequestedByEmail(),
                e.getApprovedById(),
                e.getApprovedByEmail(),
                e.getApprovalComment(),
                e.getApprovedAt(),
                e.getAttemptCount(),
                e.getMaxRetries(),
                e.getTimeoutSeconds(),
                e.isCommandSucceeded(),
                e.isRecoveryVerified(),
                e.isRollbackSupported(),
                e.isRollbackExecuted(),
                readMap(e.getRollbackStateJson()),
                e.getBeforeHealthJson() != null ? readJson(e.getBeforeHealthJson(), MetricSnapshotView.class) : null,
                e.getAfterHealthJson() != null ? readJson(e.getAfterHealthJson(), MetricSnapshotView.class) : null,
                readList(e.getExecutionLogsJson(), new TypeReference<>() {}),
                e.getResultSummary(),
                e.getErrorMessage(),
                e.getStartedAt(),
                e.getCompletedAt(),
                e.getDurationMs(),
                e.getCreatedAt()
        );
    }

    private String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON serialization failure", ex);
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

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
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
