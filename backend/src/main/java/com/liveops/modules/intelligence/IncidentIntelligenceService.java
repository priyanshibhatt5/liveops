package com.liveops.modules.intelligence;

import com.liveops.domain.*;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.anomaly.AnomalyDetection;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.intelligence.IntelligenceDtos.*;
import com.liveops.modules.intelligence.MlClientService.*;
import com.liveops.modules.shared.CorrelationIdFilter;
import com.liveops.modules.telemetry.ServiceLog;
import com.liveops.modules.telemetry.ServiceLogRepository;
import com.liveops.repository.*;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.NotFoundException;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class IncidentIntelligenceService {

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository eventRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final ServiceDependencyRepository dependencyRepository;
    private final AlertRecordRepository alertRecordRepository;
    private final AnomalyDetectionRepository anomalyRepository;
    private final ServiceLogRepository serviceLogRepository;
    private final GitHubActivityRepository githubActivityRepository;
    private final RunbookRepository runbookRepository;
    private final NotificationLogRepository notificationLogRepository;
    private final IncidentIntelligenceSnapshotRepository snapshotRepository;
    private final IncidentSimilarityFeedbackRepository feedbackRepository;
    private final MlClientService mlClientService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public IncidentIntelligenceService(
            IncidentRepository incidentRepository,
            IncidentEventRepository eventRepository,
            MonitoredServiceRepository serviceRepository,
            ServiceDependencyRepository dependencyRepository,
            AlertRecordRepository alertRecordRepository,
            AnomalyDetectionRepository anomalyRepository,
            ServiceLogRepository serviceLogRepository,
            GitHubActivityRepository githubActivityRepository,
            RunbookRepository runbookRepository,
            NotificationLogRepository notificationLogRepository,
            IncidentIntelligenceSnapshotRepository snapshotRepository,
            IncidentSimilarityFeedbackRepository feedbackRepository,
            MlClientService mlClientService,
            AuditService auditService,
            ObjectMapper objectMapper
    ) {
        this.incidentRepository = incidentRepository;
        this.eventRepository = eventRepository;
        this.serviceRepository = serviceRepository;
        this.dependencyRepository = dependencyRepository;
        this.alertRecordRepository = alertRecordRepository;
        this.anomalyRepository = anomalyRepository;
        this.serviceLogRepository = serviceLogRepository;
        this.githubActivityRepository = githubActivityRepository;
        this.runbookRepository = runbookRepository;
        this.notificationLogRepository = notificationLogRepository;
        this.snapshotRepository = snapshotRepository;
        this.feedbackRepository = feedbackRepository;
        this.mlClientService = mlClientService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public IncidentIntelligenceReportView getOrComputeIntelligence(UUID tenantId, UUID incidentId, boolean forceRefresh) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        if (!forceRefresh) {
            Optional<IncidentIntelligenceSnapshot> existing = snapshotRepository.findByTenantIdAndIncidentId(tenantId, incidentId);
            if (existing.isPresent()) {
                try {
                    IncidentIntelligenceReportView savedReport =
                            objectMapper.readValue(existing.get().getSummaryJson(), IncidentIntelligenceReportView.class);
                    return attachFeedback(tenantId, incidentId, savedReport);
                } catch (Exception ignored) {
                    // Recompute cleanly if stored JSON schema changed
                }
            }
        }

        return computeAndPersist(tenantId, incident);
    }

    @Transactional
    public IncidentIntelligenceReportView refreshIntelligence(LiveOpsPrincipal principal, UUID incidentId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, principal.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        IncidentIntelligenceReportView report = computeAndPersist(principal.tenantId(), incident);
        auditService.record(
                principal.tenantId(),
                principal.userId(),
                principal.email(),
                "INCIDENT_INTELLIGENCE_REFRESHED",
                "INCIDENT",
                incidentId.toString(),
                "Fingerprint=" + report.fingerprint().fingerprintHash() + ", model=" + report.modelVersion()
        );
        return report;
    }

    @Transactional
    public SimilarityFeedbackView submitFeedback(
            LiveOpsPrincipal principal,
            UUID incidentId,
            SimilarityFeedbackRequest request
    ) {
        UUID tenantId = principal.tenantId();
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        incidentRepository.findByIdAndTenantId(request.similarIncidentId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Referenced similar incident not found"));

        if (incidentId.equals(request.similarIncidentId())) {
            throw new IllegalArgumentException("Similar incident reference cannot equal target incident");
        }

        IncidentSimilarityFeedback feedback = feedbackRepository
                .findByTenantIdAndIncidentIdAndSimilarIncidentId(tenantId, incidentId, request.similarIncidentId())
                .map(existing -> {
                    existing.updateFeedback(request.helpful(), request.note(), principal.userId());
                    return existing;
                })
                .orElseGet(() -> new IncidentSimilarityFeedback(
                        UUID.randomUUID(),
                        tenantId,
                        incidentId,
                        request.similarIncidentId(),
                        request.helpful(),
                        request.note(),
                        principal.userId(),
                        Instant.now()
                ));

        IncidentSimilarityFeedback saved = feedbackRepository.save(feedback);
        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "INCIDENT_SIMILARITY_FEEDBACK",
                "INCIDENT",
                incidentId.toString(),
                "similarIncidentId=" + request.similarIncidentId() + ", helpful=" + request.helpful()
        );

        return new SimilarityFeedbackView(
                saved.getId(),
                saved.getIncidentId(),
                saved.getSimilarIncidentId(),
                saved.isHelpful(),
                saved.getNote(),
                saved.getSubmittedById(),
                saved.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<IntelligenceHistorySummaryView> listHistory(UUID tenantId) {
        return snapshotRepository.findTop20ByTenantIdOrderByComputedAtDesc(tenantId).stream()
                .map(s -> new IntelligenceHistorySummaryView(
                        s.getId(),
                        s.getIncidentId(),
                        s.getFingerprintHash(),
                        s.getModelVersion(),
                        s.isFallbackUsed(),
                        s.isInsufficientData(),
                        s.getRecurrenceRiskScore(),
                        s.getRecurrenceRiskBand(),
                        s.getComputedAt()
                ))
                .toList();
    }

    public Map<String, Object> getModelMetadata() {
        return mlClientService.getModelMetadata(currentCorrelationId());
    }

    @Transactional
    public ReleaseRiskResponseDto evaluateReleaseRisk(
            LiveOpsPrincipal principal,
            EvaluateReleaseRiskRequest request
    ) {
        UUID tenantId = principal.tenantId();
        String serviceName = "tenant-wide";
        String applicationId = null;
        int activeAnomalies = 0;
        if (request.serviceId() != null) {
            MonitoredService svc = serviceRepository.findByIdAndTenantId(request.serviceId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Monitored service not found"));
            serviceName = svc.getName();
            if (svc.getApplicationId() != null) {
                applicationId = svc.getApplicationId().toString();
            }
            activeAnomalies = (int) anomalyRepository
                    .findByTenantIdAndServiceIdOrderByDetectedAtDesc(tenantId, svc.getId(), PageRequest.of(0, 10))
                    .stream().filter(AnomalyDetection::isAnomaly).count();
        }

        Map<UUID, String> serviceNames = new HashMap<>();
        for (MonitoredService svc : serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
            serviceNames.put(svc.getId(), svc.getName());
        }

        List<CandidateHistoricalIncidentDto> histCandidates = incidentRepository
                .findByTenantIdOrderByUpdatedAtDesc(tenantId).stream()
                .filter(i -> i.getStatus() == IncidentStatus.RESOLVED || request.serviceId() == null || request.serviceId().equals(i.getServiceId()))
                .limit(30)
                .map(other -> new CandidateHistoricalIncidentDto(
                        other.getId().toString(),
                        other.getServiceId() != null ? serviceNames.getOrDefault(other.getServiceId(), "unknown-service") : "tenant-wide",
                        other.getTitle(),
                        other.getDescription(),
                        other.getSeverity().name(),
                        other.getFingerprint(),
                        other.getResolvedAt() != null ? other.getResolvedAt().toString() : null,
                        resolveNoteForIncident(tenantId, other)
                ))
                .toList();

        List<String> changedServices = request.serviceId() != null ? List.of(serviceName) : List.of();
        ReleaseTestResultsDto testResults = new ReleaseTestResultsDto(
                request.totalTests() != null ? request.totalTests() : 0,
                request.passedTests() != null ? request.passedTests() : 0,
                request.failedTests() != null ? request.failedTests() : 0,
                request.regressionSuitePassed()
        );
        ReleasePolicyDto policy = new ReleasePolicyDto(
                request.warnThreshold() != null ? request.warnThreshold() : 40.0,
                request.blockThreshold() != null ? request.blockThreshold() : 70.0,
                request.requireRegressionPass() == null || request.requireRegressionPass()
        );

        ReleaseRiskResponseDto result = mlClientService.evaluateReleaseRisk(new ReleaseRiskRequestDto(
                currentCorrelationId(),
                tenantId.toString(),
                applicationId,
                request.serviceId() != null ? request.serviceId().toString() : null,
                serviceName,
                request.versionTag() != null && !request.versionTag().isBlank() ? request.versionTag() : "unreleased",
                request.commitSha(),
                changedServices,
                request.changedFiles() != null ? request.changedFiles() : List.of(),
                histCandidates,
                activeAnomalies,
                testResults,
                policy
        ));

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "RELEASE_RISK_EVALUATED",
                "RELEASE",
                request.serviceId() != null ? request.serviceId().toString() : "tenant",
                "version=" + request.versionTag() + ", decision=" + result.decision() + ", score=" + result.riskScore()
        );
        return result;
    }

    private IncidentIntelligenceReportView computeAndPersist(UUID tenantId, Incident incident) {
        String correlationId = currentCorrelationId();
        Map<UUID, String> serviceNames = new HashMap<>();
        for (MonitoredService svc : serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)) {
            serviceNames.put(svc.getId(), svc.getName());
        }
        String targetServiceName = incident.getServiceId() != null
                ? serviceNames.getOrDefault(incident.getServiceId(), "unknown-service")
                : "tenant-wide";

        List<ServiceLog> recentLogs = incident.getServiceId() != null
                ? serviceLogRepository.findByTenantIdAndServiceIdAndLoggedAtBetweenOrderByLoggedAtDesc(
                        tenantId, incident.getServiceId(),
                        Instant.now().minus(6, ChronoUnit.HOURS), Instant.now(),
                        PageRequest.of(0, 12))
                : List.of();
        List<String> logMessages = recentLogs.stream().map(ServiceLog::getMessage).toList();

        List<AlertRecord> incidentAlerts = alertRecordRepository.findByTenantIdAndIncidentIdOrderByReceivedAtDesc(
                tenantId, incident.getId(), PageRequest.of(0, 10));
        Map<String, String> alertLabels = new LinkedHashMap<>();
        for (AlertRecord a : incidentAlerts) {
            alertLabels.put(a.getAlertName(), a.getSeverity().name());
        }

        FingerprintInputDto targetInput = new FingerprintInputDto(
                incident.getId().toString(),
                targetServiceName,
                incident.getTitle(),
                incident.getDescription(),
                incident.getSeverity().name(),
                incident.getSource().name(),
                logMessages,
                alertLabels
        );
        FingerprintResponseDto fingerprint = mlClientService.computeFingerprint(targetInput, correlationId);

        // Tenant-scoped candidate historical incidents (resolved or older incidents)
        List<Incident> tenantIncidents = incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        List<CandidateHistoricalIncidentDto> candidates = tenantIncidents.stream()
                .filter(other -> !other.getId().equals(incident.getId()))
                .filter(other -> other.getStatus() == IncidentStatus.RESOLVED || other.getCreatedAt().isBefore(incident.getCreatedAt()))
                .limit(40)
                .map(other -> new CandidateHistoricalIncidentDto(
                        other.getId().toString(),
                        other.getServiceId() != null ? serviceNames.getOrDefault(other.getServiceId(), "unknown-service") : "tenant-wide",
                        other.getTitle(),
                        other.getDescription(),
                        other.getSeverity().name(),
                        other.getFingerprint(),
                        other.getResolvedAt() != null ? other.getResolvedAt().toString() : null,
                        resolveNoteForIncident(tenantId, other)
                ))
                .toList();

        SimilarIncidentsResponseDto similarRes = mlClientService.findSimilarIncidents(
                new SimilarIncidentsRequestDto(correlationId, tenantId.toString(), targetInput, candidates, 5));

        List<DependencyEdgeDto> deps = dependencyRepository.findByTenantId(tenantId).stream()
                .map(d -> new DependencyEdgeDto(
                        d.getSourceServiceId().toString(),
                        serviceNames.getOrDefault(d.getSourceServiceId(), d.getSourceServiceId().toString()),
                        d.getDependsOnServiceId().toString(),
                        serviceNames.getOrDefault(d.getDependsOnServiceId(), d.getDependsOnServiceId().toString())
                ))
                .toList();

        List<AnomalySignalDto> anomalies = new ArrayList<>();
        if (incident.getServiceId() != null) {
            collectRecentAnomalies(tenantId, incident.getServiceId(), serviceNames, anomalies);
        }
        for (DependencyEdgeDto edge : deps) {
            if (incident.getServiceId() != null && edge.sourceServiceId().equals(incident.getServiceId().toString())) {
                UUID depId = UUID.fromString(edge.dependsOnServiceId());
                collectRecentAnomalies(tenantId, depId, serviceNames, anomalies);
            }
        }

        List<CommitSignalDto> recentCommits = githubActivityRepository.findTop30ByTenantIdOrderByOccurredAtDesc(tenantId).stream()
                .limit(10)
                .map(g -> new CommitSignalDto(
                        g.getServiceId().toString(),
                        serviceNames.getOrDefault(g.getServiceId(), g.getRepoName()),
                        g.getRefOrSha(),
                        g.getTitle(),
                        g.getActor(),
                        g.getOccurredAt() != null ? g.getOccurredAt().toString() : null
                ))
                .toList();

        List<LogSignalDto> logSignals = recentLogs.stream()
                .map(l -> new LogSignalDto(
                        l.getServiceId().toString(),
                        serviceNames.getOrDefault(l.getServiceId(), targetServiceName),
                        l.getLevel().name(),
                        l.getMessage(),
                        l.getLoggedAt() != null ? l.getLoggedAt().toString() : null
                ))
                .toList();

        List<AlertSignalDto> alertSignals = incidentAlerts.stream()
                .map(a -> new AlertSignalDto(
                        a.getServiceId() != null ? a.getServiceId().toString() : null,
                        a.getServiceId() != null ? serviceNames.getOrDefault(a.getServiceId(), targetServiceName) : targetServiceName,
                        a.getAlertName(),
                        a.getSeverity().name(),
                        a.getStatus().name(),
                        a.getReceivedAt() != null ? a.getReceivedAt().toString() : null
                ))
                .toList();

        RootCauseResponseDto rootCauseRes = mlClientService.rankRootCauses(new RootCauseRequestDto(
                correlationId,
                tenantId.toString(),
                incident.getId().toString(),
                incident.getServiceId() != null ? incident.getServiceId().toString() : null,
                targetServiceName,
                incident.getTitle(),
                deps,
                anomalies,
                logSignals,
                alertSignals,
                recentCommits,
                similarRes.matches()
        ));

        Instant thirtyDaysAgo = Instant.now().minus(30, ChronoUnit.DAYS);
        List<Incident> scopedHistory = tenantIncidents.stream()
                .filter(i -> !i.getCreatedAt().isBefore(thirtyDaysAgo))
                .filter(i -> incident.getServiceId() == null || incident.getServiceId().equals(i.getServiceId()))
                .toList();
        int resolved30d = (int) scopedHistory.stream().filter(i -> i.getResolvedAt() != null).count();
        double avgMttrMin = scopedHistory.stream()
                .filter(i -> i.getResolvedAt() != null)
                .mapToDouble(i -> Math.max(1.0, Duration.between(i.getCreatedAt(), i.getResolvedAt()).toMinutes()))
                .average()
                .orElse(0.0);
        int breachedCount = (int) scopedHistory.stream().filter(Incident::isSlaBreached).count();
        int reopenedTotal = scopedHistory.stream().mapToInt(Incident::getReopenedCount).sum();
        int recentGithubCount = (int) recentCommits.stream()
                .filter(c -> incident.getServiceId() == null || c.serviceId().equals(incident.getServiceId().toString()))
                .count();
        int recentAnomCount = (int) anomalies.stream()
                .filter(a -> incident.getServiceId() == null || a.serviceId().equals(incident.getServiceId().toString()))
                .count();

        RecurrenceRiskResponseDto recurrenceRes = mlClientService.estimateRecurrenceRisk(new RecurrenceRiskRequestDto(
                correlationId,
                tenantId.toString(),
                incident.getServiceId() != null ? incident.getServiceId().toString() : null,
                scopedHistory.size(),
                resolved30d,
                avgMttrMin,
                breachedCount,
                reopenedTotal,
                recentGithubCount,
                recentAnomCount
        ));

        List<NotificationLog> allNotifications = notificationLogRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId);
        List<Runbook> runbooks = runbookRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        List<CandidateRunbookDto> candidateRunbooks = runbooks.stream()
                .map(rb -> {
                    int[] counts = countRunbookOutcomes(rb, allNotifications);
                    return new CandidateRunbookDto(
                            rb.getId().toString(),
                            rb.getTitle(),
                            rb.getMarkdownSteps(),
                            rb.getActionLabel(),
                            rb.getServiceId() != null ? rb.getServiceId().toString() : null,
                            rb.getServiceId() != null ? serviceNames.getOrDefault(rb.getServiceId(), "unknown") : null,
                            counts[0],
                            counts[1]
                    );
                })
                .toList();

        RemediationRankResponseDto remediationRes = mlClientService.rankRemediations(new RemediationRankRequestDto(
                correlationId,
                tenantId.toString(),
                incident.getServiceId() != null ? incident.getServiceId().toString() : null,
                incident.getTitle(),
                incident.getDescription(),
                logMessages.stream().limit(5).toList(),
                candidateRunbooks
        ));

        Instant now = Instant.now();
        boolean fallbackUsed = "java-fallback-v1".equals(fingerprint.modelVersion()) || recurrenceRes.fallbackUsed();
        boolean insufficientData = similarRes.insufficientData() && rootCauseRes.insufficientData() && recurrenceRes.insufficientData();

        IncidentIntelligenceReportView draftReport = new IncidentIntelligenceReportView(
                UUID.randomUUID(),
                incident.getId(),
                incident.getServiceId(),
                targetServiceName,
                fingerprint,
                similarRes.matches().stream()
                        .map(m -> new AnnotatedSimilarIncidentView(
                                m.incidentId(), m.serviceName(), m.title(), m.similarityScore(),
                                m.sharedTokens(), m.resolutionNote(), m.evidence(), m.clusterId(), m.rationale(), null, null))
                        .toList(),
                similarRes.clusterCount(),
                similarRes.insufficientData(),
                similarRes.uncertainty(),
                rootCauseRes.candidates(),
                rootCauseRes.insufficientData(),
                rootCauseRes.uncertainty(),
                recurrenceRes,
                remediationRes.rankedActions(),
                fingerprint.modelVersion(),
                fallbackUsed,
                insufficientData,
                now
        );

        String summaryJson;
        try {
            summaryJson = objectMapper.writeValueAsString(draftReport);
        } catch (Exception ex) {
            summaryJson = "{}";
        }
        final String persistedSummaryJson = summaryJson;

        IncidentIntelligenceSnapshot snapshot = snapshotRepository.findByTenantIdAndIncidentId(tenantId, incident.getId())
                .map(existing -> {
                    existing.update(
                            fingerprint.fingerprintHash(),
                            fingerprint.normalizedSignature(),
                            fingerprint.modelVersion(),
                            fallbackUsed,
                            insufficientData,
                            recurrenceRes.recurrenceProbability(),
                            recurrenceRes.riskBand(),
                            persistedSummaryJson,
                            now
                    );
                    return existing;
                })
                .orElseGet(() -> new IncidentIntelligenceSnapshot(
                        draftReport.snapshotId(),
                        tenantId,
                        incident.getId(),
                        fingerprint.fingerprintHash(),
                        fingerprint.normalizedSignature(),
                        fingerprint.modelVersion(),
                        fallbackUsed,
                        insufficientData,
                        recurrenceRes.recurrenceProbability(),
                        recurrenceRes.riskBand(),
                        persistedSummaryJson,
                        now,
                        now
                ));

        IncidentIntelligenceSnapshot saved = snapshotRepository.save(snapshot);
        IncidentIntelligenceReportView persisted = new IncidentIntelligenceReportView(
                saved.getId(),
                draftReport.incidentId(),
                draftReport.serviceId(),
                draftReport.serviceName(),
                draftReport.fingerprint(),
                draftReport.similarIncidents(),
                draftReport.similarClusterCount(),
                draftReport.similarInsufficientData(),
                draftReport.similarUncertainty(),
                draftReport.rootCauseCandidates(),
                draftReport.rootCauseInsufficientData(),
                draftReport.rootCauseUncertainty(),
                draftReport.recurrenceRisk(),
                draftReport.rankedRemediations(),
                draftReport.modelVersion(),
                draftReport.fallbackUsed(),
                draftReport.insufficientData(),
                saved.getComputedAt()
        );
        return attachFeedback(tenantId, incident.getId(), persisted);
    }

    private IncidentIntelligenceReportView attachFeedback(
            UUID tenantId,
            UUID incidentId,
            IncidentIntelligenceReportView report
    ) {
        Map<String, IncidentSimilarityFeedback> bySimilarId = new HashMap<>();
        for (IncidentSimilarityFeedback fb : feedbackRepository.findByTenantIdAndIncidentIdOrderByCreatedAtDesc(tenantId, incidentId)) {
            bySimilarId.put(fb.getSimilarIncidentId().toString(), fb);
        }
        List<AnnotatedSimilarIncidentView> annotated = report.similarIncidents().stream()
                .map(m -> {
                    IncidentSimilarityFeedback fb = bySimilarId.get(m.incidentId());
                    if (fb == null) {
                        return m;
                    }
                    return new AnnotatedSimilarIncidentView(
                            m.incidentId(), m.serviceName(), m.title(), m.similarityScore(),
                            m.sharedTokens(), m.resolutionNote(), m.evidence(), m.clusterId(), m.rationale(), fb.isHelpful(), fb.getNote());
                })
                .toList();
        return new IncidentIntelligenceReportView(
                report.snapshotId(), report.incidentId(), report.serviceId(), report.serviceName(),
                report.fingerprint(), annotated, report.similarClusterCount(), report.similarInsufficientData(), report.similarUncertainty(),
                report.rootCauseCandidates(), report.rootCauseInsufficientData(), report.rootCauseUncertainty(),
                report.recurrenceRisk(), report.rankedRemediations(), report.modelVersion(),
                report.fallbackUsed(), report.insufficientData(), report.computedAt()
        );
    }

    private String resolveNoteForIncident(UUID tenantId, Incident other) {
        if (other.getStatus() != IncidentStatus.RESOLVED) {
            return null;
        }
        return eventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(other.getId(), tenantId).stream()
                .filter(e -> e.getEventType() == IncidentEventType.RESOLVED)
                .map(IncidentEvent::getMessage)
                .reduce((first, second) -> second)
                .orElse("Resolved incident");
    }

    private void collectRecentAnomalies(
            UUID tenantId,
            UUID serviceId,
            Map<UUID, String> serviceNames,
            List<AnomalySignalDto> target
    ) {
        List<AnomalyDetection> list = anomalyRepository.findByTenantIdAndServiceIdOrderByDetectedAtDesc(
                tenantId, serviceId, PageRequest.of(0, 5));
        for (AnomalyDetection a : list) {
            if (!a.isAnomaly()) {
                continue;
            }
            target.add(new AnomalySignalDto(
                    serviceId.toString(),
                    serviceNames.getOrDefault(serviceId, serviceId.toString()),
                    a.getMetricName(),
                    a.getAnomalyScore(),
                    a.getDetectedAt() != null ? a.getDetectedAt().toString() : null
            ));
        }
    }

    private int[] countRunbookOutcomes(Runbook rb, List<NotificationLog> notifications) {
        int success = 0;
        int failure = 0;
        String needle = rb.getTitle().toLowerCase(Locale.ROOT);
        for (NotificationLog log : notifications) {
            if (!"RUNBOOK".equalsIgnoreCase(log.getChannel())) {
                continue;
            }
            String detail = log.getDetail() != null ? log.getDetail().toLowerCase(Locale.ROOT) : "";
            if (!detail.contains(needle)) {
                continue;
            }
            if ("FAILED".equalsIgnoreCase(log.getStatus())) {
                failure++;
            } else if ("SENT".equalsIgnoreCase(log.getStatus()) || "EXECUTED".equalsIgnoreCase(log.getStatus())) {
                success++;
            }
        }
        return new int[]{success, failure};
    }

    private static String currentCorrelationId() {
        String corr = MDC.get(CorrelationIdFilter.MDC_KEY);
        return corr != null ? corr : UUID.randomUUID().toString();
    }
}
