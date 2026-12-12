package com.liveops.modules.analytics;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.liveops.domain.HealthCheckLog;
import com.liveops.domain.Incident;
import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import com.liveops.domain.MonitoredService;
import com.liveops.domain.Tenant;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.analytics.AnalyticsDtos.*;
import com.liveops.modules.anomaly.AnomalyDetection;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.modules.deployments.DeploymentAssessment;
import com.liveops.modules.deployments.DeploymentAssessmentRepository;
import com.liveops.modules.deployments.DeploymentDecision;
import com.liveops.modules.experiments.ExperimentExecution;
import com.liveops.modules.experiments.ExperimentExecutionRepository;
import com.liveops.modules.experiments.ExperimentOutcome;
import com.liveops.modules.experiments.ExperimentStatus;
import com.liveops.modules.experiments.FailureScenario;
import com.liveops.modules.experiments.FailureScenarioRepository;
import com.liveops.modules.experiments.ScenarioStatus;
import com.liveops.modules.intelligence.IncidentIntelligenceSnapshot;
import com.liveops.modules.intelligence.IncidentIntelligenceSnapshotRepository;
import com.liveops.modules.intelligence.IncidentSimilarityFeedback;
import com.liveops.modules.intelligence.IncidentSimilarityFeedbackRepository;
import com.liveops.modules.remediation.RemediationExecution;
import com.liveops.modules.remediation.RemediationExecutionRepository;
import com.liveops.modules.remediation.RemediationStatus;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.repository.TenantRepository;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ReliabilityAnalyticsService {

    private static final int MAX_DAILY_BUCKETS = 45;

    private final TenantRepository tenantRepository;
    private final ApplicationRepository applicationRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final IncidentRepository incidentRepository;
    private final HealthCheckLogRepository healthLogRepository;
    private final AlertRecordRepository alertRecordRepository;
    private final AnomalyDetectionRepository anomalyRepository;
    private final IncidentIntelligenceSnapshotRepository snapshotRepository;
    private final IncidentSimilarityFeedbackRepository feedbackRepository;
    private final FailureScenarioRepository scenarioRepository;
    private final ExperimentExecutionRepository experimentRepository;
    private final DeploymentAssessmentRepository deploymentRepository;
    private final RemediationExecutionRepository remediationRepository;
    private final ObjectMapper objectMapper;

    public ReliabilityAnalyticsService(
            TenantRepository tenantRepository,
            ApplicationRepository applicationRepository,
            MonitoredServiceRepository serviceRepository,
            IncidentRepository incidentRepository,
            HealthCheckLogRepository healthLogRepository,
            AlertRecordRepository alertRecordRepository,
            AnomalyDetectionRepository anomalyRepository,
            IncidentIntelligenceSnapshotRepository snapshotRepository,
            IncidentSimilarityFeedbackRepository feedbackRepository,
            FailureScenarioRepository scenarioRepository,
            ExperimentExecutionRepository experimentRepository,
            DeploymentAssessmentRepository deploymentRepository,
            RemediationExecutionRepository remediationRepository,
            ObjectMapper objectMapper
    ) {
        this.tenantRepository = tenantRepository;
        this.applicationRepository = applicationRepository;
        this.serviceRepository = serviceRepository;
        this.incidentRepository = incidentRepository;
        this.healthLogRepository = healthLogRepository;
        this.alertRecordRepository = alertRecordRepository;
        this.anomalyRepository = anomalyRepository;
        this.snapshotRepository = snapshotRepository;
        this.feedbackRepository = feedbackRepository;
        this.scenarioRepository = scenarioRepository;
        this.experimentRepository = experimentRepository;
        this.deploymentRepository = deploymentRepository;
        this.remediationRepository = remediationRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public ReliabilityAnalyticsView getReliabilityAnalytics(
            UUID tenantId,
            UUID organizationId,
            Instant fromParam,
            Instant toParam,
            UUID applicationId,
            UUID serviceId,
            IncidentSeverity severity
    ) {
        if (organizationId != null && !organizationId.equals(tenantId)) {
            throw new AccessDeniedException("Cross-organization analytics access is forbidden");
        }

        Instant to = toParam != null ? toParam : Instant.now();
        Instant from = fromParam != null ? fromParam : to.minus(Duration.ofDays(30));
        if (from.isAfter(to)) {
            throw new BadRequestException("'from' timestamp must be before or equal to 'to'");
        }

        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Organization not found"));

        if (applicationId != null) {
            applicationRepository.findByIdAndTenantId(applicationId, tenantId)
                    .orElseThrow(() -> new NotFoundException("Application not found in organization"));
        }

        List<MonitoredService> allTenantServices = serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        List<MonitoredService> scopedServices = resolveScopedServices(
                tenantId, allTenantServices, applicationId, serviceId);
        Set<UUID> scopedServiceIds = scopedServices.stream()
                .map(MonitoredService::getId)
                .collect(Collectors.toSet());
        Map<UUID, MonitoredService> serviceById = allTenantServices.stream()
                .collect(Collectors.toMap(MonitoredService::getId, s -> s));

        boolean filterByServices = applicationId != null || serviceId != null;

        List<Incident> allIncidents = incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        List<Incident> filteredIncidents = allIncidents.stream()
                .filter(i -> !i.getCreatedAt().isBefore(from) && !i.getCreatedAt().isAfter(to))
                .filter(i -> !filterByServices || (i.getServiceId() != null && scopedServiceIds.contains(i.getServiceId())))
                .filter(i -> severity == null || i.getSeverity() == severity)
                .toList();
        Set<UUID> filteredIncidentIds = filteredIncidents.stream().map(Incident::getId).collect(Collectors.toSet());

        List<HealthCheckLog> healthLogs = healthLogRepository
                .findByTenantIdAndCheckedAtBetweenOrderByCheckedAtDesc(tenantId, from, to)
                .stream()
                .filter(h -> !filterByServices || scopedServiceIds.contains(h.getServiceId()))
                .toList();

        List<AlertRecord> alerts = alertRecordRepository
                .findByTenantIdAndReceivedAtBetweenOrderByReceivedAtDesc(tenantId, from, to)
                .stream()
                .filter(a -> !filterByServices || (a.getServiceId() != null && scopedServiceIds.contains(a.getServiceId())))
                .filter(a -> severity == null || a.getSeverity() == severity)
                .toList();

        List<AnomalyDetection> anomalies = anomalyRepository
                .findByTenantIdAndDetectedAtBetweenOrderByDetectedAtDesc(tenantId, from, to)
                .stream()
                .filter(a -> !filterByServices || scopedServiceIds.contains(a.getServiceId()))
                .toList();

        List<FailureScenario> scenarios = scenarioRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId).stream()
                .filter(s -> !filterByServices || scopedServiceIds.contains(s.getTargetServiceId()))
                .toList();

        List<ExperimentExecution> experiments = experimentRepository
                .findByTenantIdOrderByStartedAtDesc(tenantId, PageRequest.of(0, 500))
                .stream()
                .filter(e -> !e.getStartedAt().isBefore(from) && !e.getStartedAt().isAfter(to))
                .filter(e -> !filterByServices || scopedServiceIds.contains(e.getTargetServiceId()))
                .toList();

        List<DeploymentAssessment> deployments = deploymentRepository
                .findByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(0, 300))
                .stream()
                .filter(d -> !d.getCreatedAt().isBefore(from) && !d.getCreatedAt().isAfter(to))
                .filter(d -> !filterByServices || (d.getServiceId() != null && scopedServiceIds.contains(d.getServiceId())))
                .toList();

        List<RemediationExecution> remediations = remediationRepository
                .findByTenantIdOrderByCreatedAtDesc(tenantId, PageRequest.of(0, 300))
                .stream()
                .filter(r -> !r.getCreatedAt().isBefore(from) && !r.getCreatedAt().isAfter(to))
                .filter(r -> !filterByServices || scopedServiceIds.contains(r.getServiceId()))
                .toList();

        List<IncidentIntelligenceSnapshot> snapshots = snapshotRepository
                .findByTenantIdOrderByComputedAtDesc(tenantId)
                .stream()
                .filter(s -> !s.getComputedAt().isBefore(from) && !s.getComputedAt().isAfter(to))
                .filter(s -> (!filterByServices && severity == null) || filteredIncidentIds.contains(s.getIncidentId()))
                .toList();

        List<IncidentSimilarityFeedback> feedbacks = feedbackRepository
                .findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .filter(f -> !f.getCreatedAt().isBefore(from) && !f.getCreatedAt().isAfter(to))
                .filter(f -> (!filterByServices && severity == null) || filteredIncidentIds.contains(f.getIncidentId()))
                .toList();

        List<RecurringPatternView> recurringPatterns = computeRecurringPatterns(filteredIncidents);
        long recurringIncidentCount = computeRecurringIncidentCount(filteredIncidents);

        ReliabilitySummaryMetrics summary = computeSummary(
                filteredIncidents, healthLogs, alerts, remediations, recurringIncidentCount);
        List<IncidentFrequencyPoint> incidentSeries = computeIncidentSeries(filteredIncidents, from, to);
        List<SeverityLatencyStat> latencyBySeverity = computeSeverityLatencyStats(filteredIncidents);
        List<ServiceAvailabilityPoint> serviceAvailability = computeServiceAvailability(
                scopedServices, healthLogs, filteredIncidents, scenarios);
        AnomalySummary anomalySummary = computeAnomalySummary(anomalies, from, to);
        FalsePositiveSummary fpSummary = computeFalsePositiveSummary(feedbacks, anomalies, alerts, filteredIncidents);
        RootCausePerformanceView rcaPerf = computeRootCausePerformance(snapshots, feedbacks);
        RegressionCoverageView regressionCov = computeRegressionCoverage(scopedServices, scenarios);
        ExperimentSuccessSummary expSummary = computeExperimentSummary(experiments, from, to);
        DeploymentRiskSummary depSummary = computeDeploymentSummary(deployments, serviceById);

        FilterSummary filterSummary = new FilterSummary(
                tenant.getId(),
                tenant.getName(),
                from,
                to,
                applicationId,
                serviceId,
                severity,
                scopedServices.size()
        );

        return new ReliabilityAnalyticsView(
                filterSummary,
                summary,
                incidentSeries,
                latencyBySeverity,
                serviceAvailability,
                recurringPatterns,
                anomalySummary,
                fpSummary,
                rcaPerf,
                regressionCov,
                expSummary,
                depSummary
        );
    }

    private List<MonitoredService> resolveScopedServices(
            UUID tenantId,
            List<MonitoredService> allServices,
            UUID applicationId,
            UUID serviceId
    ) {
        if (serviceId != null) {
            MonitoredService svc = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                    .orElseThrow(() -> new NotFoundException("Service not found in organization"));
            if (applicationId != null && !applicationId.equals(svc.getApplicationId())) {
                throw new BadRequestException("Service does not belong to the specified application");
            }
            return List.of(svc);
        }
        if (applicationId != null) {
            return allServices.stream()
                    .filter(s -> applicationId.equals(s.getApplicationId()))
                    .toList();
        }
        return allServices;
    }

    private ReliabilitySummaryMetrics computeSummary(
            List<Incident> incidents,
            List<HealthCheckLog> healthLogs,
            List<AlertRecord> alerts,
            List<RemediationExecution> remediations,
            long recurringIncidentCount
    ) {
        long total = incidents.size();
        long open = incidents.stream().filter(i -> i.getStatus() == IncidentStatus.OPEN).count();
        long acked = incidents.stream()
                .filter(i -> i.getStatus() == IncidentStatus.ACKNOWLEDGED || i.getStatus() == IncidentStatus.INVESTIGATING)
                .count();
        long resolved = incidents.stream().filter(i -> i.getStatus() == IncidentStatus.RESOLVED).count();
        long breached = incidents.stream().filter(Incident::isSlaBreached).count();

        double slaCompliance = total == 0 ? 100.0 : round2(((double) (total - breached) * 100.0) / total);
        double mtta = averageAckSeconds(incidents);
        double mttr = averageResolveSeconds(incidents);

        long totalChecks = healthLogs.size();
        long healthyChecks = healthLogs.stream().filter(HealthCheckLog::isHealthy).count();
        double availability = totalChecks == 0 ? 100.0 : round2(((double) healthyChecks * 100.0) / totalChecks);

        long totalAlertOccurrences = Math.max(alerts.size(), incidents.stream().mapToLong(Incident::getAlertCount).sum());
        long dedupSaved = Math.max(0L, incidents.stream().mapToLong(Incident::getAlertCount).sum() - total);

        double recurrenceRate = total == 0 ? 0.0 : round2(((double) recurringIncidentCount * 100.0) / total);

        long remCount = remediations.size();
        long remTerminal = remediations.stream()
                .filter(r -> r.getStatus() == RemediationStatus.COMPLETED
                        || r.getStatus() == RemediationStatus.FAILED
                        || r.getStatus() == RemediationStatus.TIMED_OUT
                        || r.getStatus() == RemediationStatus.ROLLED_BACK)
                .count();
        long remVerified = remediations.stream().filter(RemediationExecution::isRecoveryVerified).count();
        Double remVerifyPct = remTerminal == 0 ? null : round2(((double) remVerified * 100.0) / remTerminal);

        return new ReliabilitySummaryMetrics(
                total,
                open,
                acked,
                resolved,
                breached,
                slaCompliance,
                mtta,
                mttr,
                availability,
                recurringIncidentCount,
                recurrenceRate,
                totalAlertOccurrences,
                dedupSaved,
                remCount,
                remVerifyPct
        );
    }

    private List<IncidentFrequencyPoint> computeIncidentSeries(List<Incident> incidents, Instant from, Instant to) {
        List<LocalDate> dates = buildDateBuckets(from, to);
        Map<LocalDate, List<Incident>> grouped = incidents.stream()
                .collect(Collectors.groupingBy(i -> i.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate()));

        List<IncidentFrequencyPoint> points = new ArrayList<>(dates.size());
        for (LocalDate day : dates) {
            List<Incident> list = grouped.getOrDefault(day, List.of());
            long crit = list.stream().filter(i -> i.getSeverity() == IncidentSeverity.CRITICAL).count();
            long high = list.stream().filter(i -> i.getSeverity() == IncidentSeverity.HIGH).count();
            long med = list.stream().filter(i -> i.getSeverity() == IncidentSeverity.MEDIUM).count();
            long low = list.stream().filter(i -> i.getSeverity() == IncidentSeverity.LOW).count();
            long res = list.stream().filter(i -> i.getStatus() == IncidentStatus.RESOLVED).count();
            points.add(new IncidentFrequencyPoint(day.toString(), list.size(), crit, high, med, low, res));
        }
        return points;
    }

    private List<SeverityLatencyStat> computeSeverityLatencyStats(List<Incident> incidents) {
        List<SeverityLatencyStat> stats = new ArrayList<>();
        for (IncidentSeverity sev : IncidentSeverity.values()) {
            List<Incident> subset = incidents.stream().filter(i -> i.getSeverity() == sev).toList();
            long breached = subset.stream().filter(Incident::isSlaBreached).count();
            stats.add(new SeverityLatencyStat(
                    sev.name(),
                    subset.size(),
                    averageAckSeconds(subset),
                    averageResolveSeconds(subset),
                    breached
            ));
        }
        return stats;
    }

    private List<ServiceAvailabilityPoint> computeServiceAvailability(
            List<MonitoredService> services,
            List<HealthCheckLog> healthLogs,
            List<Incident> incidents,
            List<FailureScenario> scenarios
    ) {
        Map<UUID, List<HealthCheckLog>> logsByService = healthLogs.stream()
                .collect(Collectors.groupingBy(HealthCheckLog::getServiceId));
        Map<UUID, Long> incidentsByService = incidents.stream()
                .filter(i -> i.getServiceId() != null)
                .collect(Collectors.groupingBy(Incident::getServiceId, Collectors.counting()));
        Map<UUID, List<FailureScenario>> scenariosByService = scenarios.stream()
                .collect(Collectors.groupingBy(FailureScenario::getTargetServiceId));

        return services.stream().map(svc -> {
            List<HealthCheckLog> svcLogs = logsByService.getOrDefault(svc.getId(), List.of());
            long checks = svcLogs.size();
            long healthy = svcLogs.stream().filter(HealthCheckLog::isHealthy).count();
            double avail = checks == 0
                    ? (svc.getCurrentStatus().name().equals("HEALTHY") ? 100.0 : svc.getCurrentStatus().name().equals("DOWN") ? 0.0 : 100.0)
                    : round2(((double) healthy * 100.0) / checks);
            double avgLat = round2(svcLogs.stream().mapToLong(HealthCheckLog::getLatencyMs).average().orElse(0.0));
            List<FailureScenario> svcScenarios = scenariosByService.getOrDefault(svc.getId(), List.of());
            long verifiedCount = svcScenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.VERIFIED).count();
            return new ServiceAvailabilityPoint(
                    svc.getId(),
                    svc.getName(),
                    svc.getCurrentStatus().name(),
                    checks,
                    healthy,
                    avail,
                    avgLat,
                    incidentsByService.getOrDefault(svc.getId(), 0L),
                    svcScenarios.size(),
                    verifiedCount
            );
        }).toList();
    }

    private List<RecurringPatternView> computeRecurringPatterns(List<Incident> incidents) {
        Map<String, List<Incident>> byFingerprint = incidents.stream()
                .filter(i -> i.getFingerprint() != null && !i.getFingerprint().isBlank())
                .collect(Collectors.groupingBy(Incident::getFingerprint));

        return byFingerprint.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .sorted((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()))
                .limit(10)
                .map(entry -> {
                    List<Incident> group = entry.getValue();
                    Incident latest = group.stream()
                            .max(Comparator.comparing(Incident::getUpdatedAt))
                            .orElse(group.get(0));
                    return new RecurringPatternView(
                            entry.getKey(),
                            latest.getTitle(),
                            group.size(),
                            latest.getUpdatedAt(),
                            latest.getId()
                    );
                })
                .toList();
    }

    private long computeRecurringIncidentCount(List<Incident> incidents) {
        Map<String, Long> counts = incidents.stream()
                .filter(i -> i.getFingerprint() != null && !i.getFingerprint().isBlank())
                .collect(Collectors.groupingBy(Incident::getFingerprint, Collectors.counting()));
        return counts.values().stream().filter(c -> c > 1).mapToLong(Long::longValue).sum();
    }

    private AnomalySummary computeAnomalySummary(List<AnomalyDetection> anomalies, Instant from, Instant to) {
        long evaluated = anomalies.size();
        long anomalous = anomalies.stream().filter(AnomalyDetection::isAnomaly).count();
        double rate = evaluated == 0 ? 0.0 : round2(((double) anomalous * 100.0) / evaluated);

        List<LocalDate> dates = buildDateBuckets(from, to);
        Map<LocalDate, List<AnomalyDetection>> grouped = anomalies.stream()
                .collect(Collectors.groupingBy(a -> a.getDetectedAt().atZone(ZoneOffset.UTC).toLocalDate()));

        List<AnomalyFrequencyPoint> series = new ArrayList<>(dates.size());
        for (LocalDate day : dates) {
            List<AnomalyDetection> list = grouped.getOrDefault(day, List.of());
            long dayAnom = list.stream().filter(AnomalyDetection::isAnomaly).count();
            double avgScore = round2(list.stream().mapToDouble(AnomalyDetection::getAnomalyScore).average().orElse(0.0));
            series.add(new AnomalyFrequencyPoint(day.toString(), list.size(), dayAnom, avgScore));
        }

        return new AnomalySummary(evaluated, anomalous, rate, series);
    }

    private FalsePositiveSummary computeFalsePositiveSummary(
            List<IncidentSimilarityFeedback> feedbacks,
            List<AnomalyDetection> anomalies,
            List<AlertRecord> alerts,
            List<Incident> incidents
    ) {
        long totalFeedback = feedbacks.size();
        long unhelpfulFeedback = feedbacks.stream().filter(f -> !f.isHelpful()).count();
        boolean insufficient = totalFeedback == 0;
        Double feedbackFpRate = insufficient ? null : round2(((double) unhelpfulFeedback * 100.0) / totalFeedback);

        List<AnomalyDetection> anomalousReadings = anomalies.stream().filter(AnomalyDetection::isAnomaly).toList();
        long totalAnom = anomalousReadings.size();
        Set<UUID> servicesWithRealIncidents = incidents.stream()
                .filter(i -> i.getServiceId() != null)
                .map(Incident::getServiceId)
                .collect(Collectors.toSet());
        Set<UUID> servicesWithAlerts = alerts.stream()
                .filter(a -> a.getServiceId() != null && a.getIncidentId() != null)
                .map(AlertRecord::getServiceId)
                .collect(Collectors.toSet());
        servicesWithRealIncidents.addAll(servicesWithAlerts);

        long standaloneAnomalies = anomalousReadings.stream()
                .filter(a -> !servicesWithRealIncidents.contains(a.getServiceId()))
                .count();
        double nonEscalatedRatio = totalAnom == 0 ? 0.0 : round2(((double) standaloneAnomalies * 100.0) / totalAnom);
        long dedupSaved = Math.max(0L, incidents.stream().mapToLong(Incident::getAlertCount).sum() - incidents.size());

        String note = insufficient
                ? "No operator feedback submitted yet on ML matches; showing non-escalated anomaly ratio separately."
                : "Computed directly from stored operator similarity/RCA feedback ratings and non-escalated anomaly ratio.";

        return new FalsePositiveSummary(
                feedbackFpRate,
                unhelpfulFeedback,
                totalFeedback,
                standaloneAnomalies,
                totalAnom,
                nonEscalatedRatio,
                dedupSaved,
                insufficient,
                note
        );
    }

    private RootCausePerformanceView computeRootCausePerformance(
            List<IncidentIntelligenceSnapshot> snapshots,
            List<IncidentSimilarityFeedback> feedbacks
    ) {
        long totalSnapshots = snapshots.size();
        long fallbackCount = snapshots.stream().filter(IncidentIntelligenceSnapshot::isFallbackUsed).count();
        long mlCount = totalSnapshots - fallbackCount;

        List<Double> topCandidateScores = new ArrayList<>();
        for (IncidentIntelligenceSnapshot snap : snapshots) {
            try {
                JsonNode root = objectMapper.readTree(snap.getSummaryJson());
                JsonNode candidates = root.get("rootCauseCandidates");
                if (candidates != null && candidates.isArray() && !candidates.isEmpty()) {
                    JsonNode first = candidates.get(0);
                    double score = first.hasNonNull("score")
                            ? first.get("score").asDouble()
                            : (first.hasNonNull("confidence") ? first.get("confidence").asDouble() : 0.0);
                    if (score <= 1.0) {
                        score *= 100.0;
                    }
                    topCandidateScores.add(score);
                }
            } catch (Exception ignored) {
                // ignore malformed summaryJson rows cleanly
            }
        }
        double avgScore = round2(topCandidateScores.stream().mapToDouble(Double::doubleValue).average().orElse(0.0));

        long totalFeedback = feedbacks.size();
        long helpful = feedbacks.stream().filter(IncidentSimilarityFeedback::isHelpful).count();
        Double helpfulRate = totalFeedback == 0 ? null : round2(((double) helpful * 100.0) / totalFeedback);

        return new RootCausePerformanceView(
                totalSnapshots,
                mlCount,
                fallbackCount,
                avgScore,
                helpfulRate,
                helpful,
                totalFeedback
        );
    }

    private RegressionCoverageView computeRegressionCoverage(
            List<MonitoredService> scopedServices,
            List<FailureScenario> scenarios
    ) {
        long totalServices = scopedServices.size();
        Set<UUID> coveredServiceIds = scenarios.stream()
                .filter(s -> s.getStatus() == ScenarioStatus.VERIFIED)
                .map(FailureScenario::getTargetServiceId)
                .collect(Collectors.toSet());
        long coveredCount = scopedServices.stream()
                .filter(s -> coveredServiceIds.contains(s.getId()))
                .count();
        double covPct = totalServices == 0 ? 0.0 : round2(((double) coveredCount * 100.0) / totalServices);

        long totalScenarios = scenarios.size();
        long verified = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.VERIFIED).count();
        long approved = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.APPROVED).count();
        long candidate = scenarios.stream().filter(s -> s.getStatus() == ScenarioStatus.CANDIDATE).count();

        return new RegressionCoverageView(
                totalServices,
                coveredCount,
                covPct,
                totalScenarios,
                verified,
                approved,
                candidate
        );
    }

    private ExperimentSuccessSummary computeExperimentSummary(
            List<ExperimentExecution> experiments,
            Instant from,
            Instant to
    ) {
        long total = experiments.size();
        long passed = experiments.stream().filter(e -> e.getOutcome() == ExperimentOutcome.PASSED).count();
        long failed = experiments.stream()
                .filter(e -> e.getOutcome() == ExperimentOutcome.FAILED_NOT_REPRODUCED
                        || e.getOutcome() == ExperimentOutcome.FAILED_RECOVERY_UNVERIFIED
                        || e.getOutcome() == ExperimentOutcome.PRECONDITION_FAILED
                        || e.getOutcome() == ExperimentOutcome.ERROR
                        || e.getStatus() == ExperimentStatus.FAILED)
                .count();
        long cancelledOrTimedOut = experiments.stream()
                .filter(e -> e.getStatus() == ExperimentStatus.CANCELLED
                        || e.getStatus() == ExperimentStatus.TIMED_OUT
                        || e.getOutcome() == ExperimentOutcome.CANCELLED
                        || e.getOutcome() == ExperimentOutcome.TIMED_OUT)
                .count();
        long decided = passed + failed;
        Double passRate = decided == 0 ? null : round2(((double) passed * 100.0) / decided);

        List<LocalDate> dates = buildDateBuckets(from, to);
        Map<LocalDate, List<ExperimentExecution>> grouped = experiments.stream()
                .collect(Collectors.groupingBy(e -> e.getStartedAt().atZone(ZoneOffset.UTC).toLocalDate()));
        List<ExperimentOutcomeTrendPoint> trend = new ArrayList<>(dates.size());
        for (LocalDate day : dates) {
            List<ExperimentExecution> dayRuns = grouped.getOrDefault(day, List.of());
            long dPass = dayRuns.stream().filter(e -> e.getOutcome() == ExperimentOutcome.PASSED).count();
            long dFail = dayRuns.stream()
                    .filter(e -> e.getOutcome() == ExperimentOutcome.FAILED_NOT_REPRODUCED
                            || e.getOutcome() == ExperimentOutcome.FAILED_RECOVERY_UNVERIFIED
                            || e.getOutcome() == ExperimentOutcome.PRECONDITION_FAILED
                            || e.getOutcome() == ExperimentOutcome.ERROR
                            || e.getStatus() == ExperimentStatus.FAILED)
                    .count();
            trend.add(new ExperimentOutcomeTrendPoint(day.toString(), dayRuns.size(), dPass, dFail));
        }

        return new ExperimentSuccessSummary(total, passed, failed, cancelledOrTimedOut, passRate, trend);
    }

    private DeploymentRiskSummary computeDeploymentSummary(
            List<DeploymentAssessment> deployments,
            Map<UUID, MonitoredService> serviceById
    ) {
        long total = deployments.size();
        long passCount = deployments.stream().filter(d -> d.getDecision() == DeploymentDecision.PASS).count();
        long warnCount = deployments.stream().filter(d -> d.getDecision() == DeploymentDecision.WARNING).count();
        long blockCount = deployments.stream().filter(d -> d.getDecision() == DeploymentDecision.BLOCK).count();
        double avgRisk = round2(deployments.stream().mapToDouble(DeploymentAssessment::getRiskScore).average().orElse(0.0));
        long expExecuted = deployments.stream().filter(DeploymentAssessment::isExperimentsActuallyExecuted).count();

        List<DeploymentRiskHistoryPoint> history = deployments.stream()
                .limit(30)
                .map(d -> {
                    MonitoredService svc = d.getServiceId() != null ? serviceById.get(d.getServiceId()) : null;
                    return new DeploymentRiskHistoryPoint(
                            d.getId(),
                            d.getServiceId(),
                            svc != null ? svc.getName() : "Multi / Unmapped",
                            d.getRepoFullName(),
                            d.getPrNumber(),
                            d.getCommitSha(),
                            round2(d.getRiskScore()),
                            d.getDecision().name(),
                            d.isExperimentsActuallyExecuted(),
                            d.getCreatedAt()
                    );
                })
                .toList();

        return new DeploymentRiskSummary(total, passCount, warnCount, blockCount, avgRisk, expExecuted, history);
    }

    private List<LocalDate> buildDateBuckets(Instant from, Instant to) {
        LocalDate end = to.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate start = from.atZone(ZoneOffset.UTC).toLocalDate();
        long spanDays = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        if (spanDays > MAX_DAILY_BUCKETS) {
            start = end.minusDays(MAX_DAILY_BUCKETS - 1);
        }
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate cur = start; !cur.isAfter(end); cur = cur.plusDays(1)) {
            days.add(cur);
        }
        return days;
    }

    private double averageAckSeconds(List<Incident> incidents) {
        return round2(incidents.stream()
                .filter(i -> i.getAcknowledgedAt() != null)
                .mapToLong(i -> Math.max(0L, Duration.between(i.getCreatedAt(), i.getAcknowledgedAt()).toSeconds()))
                .average()
                .orElse(0.0));
    }

    private double averageResolveSeconds(List<Incident> incidents) {
        return round2(incidents.stream()
                .filter(i -> i.getResolvedAt() != null)
                .mapToLong(i -> Math.max(0L, Duration.between(i.getCreatedAt(), i.getResolvedAt()).toSeconds()))
                .average()
                .orElse(0.0));
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
