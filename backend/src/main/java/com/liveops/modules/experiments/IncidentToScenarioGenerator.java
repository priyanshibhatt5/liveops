package com.liveops.modules.experiments;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentEvent;
import com.liveops.domain.IncidentStatus;
import com.liveops.domain.MonitoredService;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.modules.intelligence.IncidentIntelligenceService;
import com.liveops.modules.intelligence.IntelligenceDtos.IncidentIntelligenceReportView;
import com.liveops.modules.telemetry.MetricSample;
import com.liveops.modules.telemetry.MetricSampleRepository;
import com.liveops.modules.telemetry.ServiceLog;
import com.liveops.modules.telemetry.ServiceLogRepository;
import com.liveops.repository.IncidentEventRepository;
import com.liveops.service.BadRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class IncidentToScenarioGenerator {

    private final IncidentEventRepository eventRepository;
    private final AlertRecordRepository alertRecordRepository;
    private final MetricSampleRepository metricSampleRepository;
    private final ServiceLogRepository serviceLogRepository;
    private final IncidentIntelligenceService intelligenceService;

    public IncidentToScenarioGenerator(
            IncidentEventRepository eventRepository,
            AlertRecordRepository alertRecordRepository,
            MetricSampleRepository metricSampleRepository,
            ServiceLogRepository serviceLogRepository,
            IncidentIntelligenceService intelligenceService
    ) {
        this.eventRepository = eventRepository;
        this.alertRecordRepository = alertRecordRepository;
        this.metricSampleRepository = metricSampleRepository;
        this.serviceLogRepository = serviceLogRepository;
        this.intelligenceService = intelligenceService;
    }

    public record GeneratedCandidate(
            String title,
            String description,
            ExperimentFailureType failureType,
            String targetEnvironment,
            PreconditionsSpec preconditions,
            FaultParametersSpec faultParameters,
            String expectedSystemBehaviour,
            String expectedRecoveryBehaviour,
            ResourceLimitsSpec resourceLimits,
            int timeoutSeconds,
            String cleanupProcedure,
            VerificationCriteriaSpec verificationCriteria,
            List<SelectedMetricEvidence> selectedMetrics,
            List<SelectedEventEvidence> selectedEvents,
            List<UUID> historicalIncidentIds,
            String failureSignature
    ) {}

    public GeneratedCandidate analyzeAndBuildCandidate(
            UUID tenantId,
            Incident incident,
            MonitoredService service,
            String requestedEnvironment,
            ExperimentFailureType failureTypeOverride,
            String customTitle
    ) {
        if (incident.getStatus() != IncidentStatus.RESOLVED) {
            throw new BadRequestException(
                    "Only RESOLVED incidents can be converted into regression scenarios (current status: "
                            + incident.getStatus() + ")");
        }

        Instant from = incident.getCreatedAt().minus(15, ChronoUnit.MINUTES);
        Instant to = (incident.getResolvedAt() != null ? incident.getResolvedAt() : Instant.now())
                .plus(5, ChronoUnit.MINUTES);

        List<IncidentEvent> events = eventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(incident.getId(), tenantId);
        List<AlertRecord> alerts = alertRecordRepository.findByTenantIdAndIncidentIdOrderByReceivedAtDesc(
                tenantId, incident.getId(), PageRequest.of(0, 20));
        List<ServiceLog> logs = service != null
                ? serviceLogRepository.findByTenantIdAndServiceIdAndLoggedAtBetweenOrderByLoggedAtDesc(
                        tenantId, service.getId(), from, to, PageRequest.of(0, 25))
                : List.of();
        List<MetricSample> metrics = service != null
                ? metricSampleRepository.findByTenantIdAndServiceIdAndRecordedAtBetweenOrderByRecordedAtDesc(
                        tenantId, service.getId(), from, to, PageRequest.of(0, 120))
                : List.of();

        IncidentIntelligenceReportView intel = intelligenceService.getOrComputeIntelligence(tenantId, incident.getId(), false);

        ExperimentFailureType failureType = failureTypeOverride != null
                ? failureTypeOverride
                : inferFailureType(incident, service, alerts, logs);

        String targetEnv = resolveSafeEnvironment(requestedEnvironment);
        String component = inferComponent(service, failureType);

        List<SelectedMetricEvidence> selectedMetrics = selectMetricEvidence(metrics);
        List<SelectedEventEvidence> selectedEvents = selectEventEvidence(events);
        List<UUID> historicalIds = extractHistoricalIds(intel);

        FaultParametersSpec faultParams = defaultFaultParameters(failureType, component);
        ResourceLimitsSpec resourceLimits = defaultResourceLimits(failureType);
        PreconditionsSpec preconditions = new PreconditionsSpec(
                service != null ? service.getHealthUrl() : "/health",
                5.0,
                500.0,
                true
        );
        VerificationCriteriaSpec criteria = defaultCriteria(failureType);

        String title = (customTitle != null && !customTitle.isBlank())
                ? customTitle.trim()
                : buildTitle(failureType, service != null ? service.getName() : "service", incident.getTitle());

        String signature = intel.fingerprint() != null && intel.fingerprint().normalizedSignature() != null
                ? truncate(intel.fingerprint().normalizedSignature(), 200)
                : truncate(incident.getFingerprint(), 200);

        String description = buildDescription(incident, alerts, logs, intel, failureType);

        return new GeneratedCandidate(
                truncate(title, 200),
                description,
                failureType,
                targetEnv,
                preconditions,
                faultParams,
                defaultExpectedSystemBehaviour(failureType, component),
                defaultExpectedRecoveryBehaviour(failureType, component),
                resourceLimits,
                30,
                failureType.getDefaultCleanupProcedure(),
                criteria,
                selectedMetrics,
                selectedEvents,
                historicalIds,
                signature
        );
    }

    public FaultParametersSpec defaultFaultParameters(ExperimentFailureType type, String component) {
        return switch (type) {
            case SERVICE_LATENCY -> new FaultParametersSpec(650, null, null, null, null, 2, 4, component);
            case HTTP_FAILURE -> new FaultParametersSpec(null, 0.75, null, null, null, 2, 6, component);
            case PAYMENT_TIMEOUT -> new FaultParametersSpec(null, null, true, null, null, 2, 4, "payment-service");
            case QUEUE_BACKLOG -> new FaultParametersSpec(null, null, null, null, true, 2, 5, "background-worker");
            case DB_POOL_STRESS -> new FaultParametersSpec(null, null, null, true, null, 2, 4, "database");
        };
    }

    public ResourceLimitsSpec defaultResourceLimits(ExperimentFailureType type) {
        int maxLat = type == ExperimentFailureType.SERVICE_LATENCY ? 3000 : 5000;
        return new ResourceLimitsSpec(2, 10, maxLat, 1.0, 60, 256);
    }

    public VerificationCriteriaSpec defaultCriteria(ExperimentFailureType type) {
        return switch (type) {
            case SERVICE_LATENCY -> new VerificationCriteriaSpec(true, true, true, 0.0, 250.0, 5.0, 500.0, 3);
            case HTTP_FAILURE -> new VerificationCriteriaSpec(true, true, true, 15.0, 0.0, 5.0, 500.0, 3);
            case PAYMENT_TIMEOUT -> new VerificationCriteriaSpec(true, true, true, 25.0, 0.0, 5.0, 600.0, 3);
            case QUEUE_BACKLOG -> new VerificationCriteriaSpec(true, true, true, 0.0, 100.0, 5.0, 600.0, 3);
            case DB_POOL_STRESS -> new VerificationCriteriaSpec(true, true, true, 25.0, 0.0, 5.0, 600.0, 3);
        };
    }

    public String defaultExpectedSystemBehaviour(ExperimentFailureType type, String component) {
        return switch (type) {
            case SERVICE_LATENCY -> "Target component " + component + " exhibits controlled latency surge without crashing host process.";
            case HTTP_FAILURE -> "Target component " + component + " returns elevated HTTP 500 error responses matching historical alert signature.";
            case PAYMENT_TIMEOUT -> "Payment gateway calls fail with HTTP 504 timeout and payment-service health degrades within timeout bounds.";
            case QUEUE_BACKLOG -> "Background worker queue depth grows under fault window while worker latency increases above baseline.";
            case DB_POOL_STRESS -> "Database pool utilization spikes to exhaustion (>=80%) and downstream checkouts fail gracefully with 503.";
        };
    }

    public String defaultExpectedRecoveryBehaviour(ExperimentFailureType type, String component) {
        return switch (type) {
            case SERVICE_LATENCY -> "After latency fault reset, latency returns below post-cleanup threshold and health checks return HTTP 200.";
            case HTTP_FAILURE -> "After HTTP 500 fault reset, error rate drops below 5% and target reports HEALTHY.";
            case PAYMENT_TIMEOUT -> "After payment timeout reset, payment-service health returns HTTP 200 and probes succeed.";
            case QUEUE_BACKLOG -> "After queue backlog reset, queue drains and worker health returns to healthy state.";
            case DB_POOL_STRESS -> "After DB pool reset, pool utilization recovers below saturation and database health returns HTTP 200.";
        };
    }

    private ExperimentFailureType inferFailureType(
            Incident incident,
            MonitoredService service,
            List<AlertRecord> alerts,
            List<ServiceLog> logs
    ) {
        StringBuilder corpus = new StringBuilder();
        corpus.append(incident.getTitle()).append(' ');
        if (incident.getDescription() != null) corpus.append(incident.getDescription()).append(' ');
        if (incident.getFingerprint() != null) corpus.append(incident.getFingerprint()).append(' ');
        if (service != null) {
            corpus.append(service.getName()).append(' ').append(service.getServiceKey()).append(' ');
        }
        alerts.forEach(a -> corpus.append(a.getAlertName()).append(' ').append(a.getSummary() != null ? a.getSummary() : "").append(' '));
        logs.forEach(l -> corpus.append(l.getMessage()).append(' '));

        String text = corpus.toString().toLowerCase(Locale.ROOT);
        if (text.contains("db_pool") || text.contains("pool exhaust") || text.contains("connection pool") || text.contains("database")) {
            return ExperimentFailureType.DB_POOL_STRESS;
        }
        if (text.contains("payment") && (text.contains("timeout") || text.contains("gateway") || text.contains("504") || text.contains("retry"))) {
            return ExperimentFailureType.PAYMENT_TIMEOUT;
        }
        if (text.contains("queue") || text.contains("backlog") || text.contains("worker")) {
            return ExperimentFailureType.QUEUE_BACKLOG;
        }
        if (text.contains("latency") || text.contains("slow") || text.contains("response_time")) {
            return ExperimentFailureType.SERVICE_LATENCY;
        }
        if (text.contains("500") || text.contains("503") || text.contains("error_rate") || text.contains("http")) {
            return ExperimentFailureType.HTTP_FAILURE;
        }
        if (service != null && service.getServiceKey().toLowerCase(Locale.ROOT).contains("payment")) {
            return ExperimentFailureType.PAYMENT_TIMEOUT;
        }
        return ExperimentFailureType.HTTP_FAILURE;
    }

    private String resolveSafeEnvironment(String requestedEnvironment) {
        if (requestedEnvironment != null && !requestedEnvironment.isBlank()) {
            if (!ExperimentFailureType.isIsolatedEnvironmentAllowed(requestedEnvironment)) {
                throw new BadRequestException("Destructive scenarios cannot target production environment: " + requestedEnvironment);
            }
            return requestedEnvironment.trim().toUpperCase(Locale.ROOT);
        }
        return "STAGING";
    }

    private String inferComponent(MonitoredService service, ExperimentFailureType type) {
        if (service != null) {
            String key = (service.getServiceKey() + " " + service.getName() + " " + service.getHealthUrl()).toLowerCase(Locale.ROOT);
            for (String candidate : List.of("payment-service", "order-service", "inventory-service", "database", "background-worker")) {
                if (key.contains(candidate) || key.contains(candidate.replace("-service", ""))) {
                    return candidate;
                }
            }
        }
        return switch (type) {
            case PAYMENT_TIMEOUT -> "payment-service";
            case DB_POOL_STRESS -> "database";
            case QUEUE_BACKLOG -> "background-worker";
            case SERVICE_LATENCY, HTTP_FAILURE -> "order-service";
        };
    }

    private List<SelectedMetricEvidence> selectMetricEvidence(List<MetricSample> samples) {
        if (samples.isEmpty()) return List.of();
        Map<String, List<MetricSample>> grouped = new LinkedHashMap<>();
        for (MetricSample s : samples) {
            grouped.computeIfAbsent(s.getMetricName(), k -> new ArrayList<>()).add(s);
        }
        List<SelectedMetricEvidence> result = new ArrayList<>();
        for (Map.Entry<String, List<MetricSample>> entry : grouped.entrySet()) {
            List<MetricSample> group = entry.getValue();
            double peak = group.stream().mapToDouble(MetricSample::getMetricValue).max().orElse(0.0);
            double baseline = group.stream().mapToDouble(MetricSample::getMetricValue).min().orElse(0.0);
            MetricSample latest = group.get(0);
            result.add(new SelectedMetricEvidence(
                    entry.getKey(),
                    Math.round(peak * 100.0) / 100.0,
                    Math.round(baseline * 100.0) / 100.0,
                    latest.getUnit(),
                    latest.getRecordedAt()
            ));
            if (result.size() >= 8) break;
        }
        return result;
    }

    private List<SelectedEventEvidence> selectEventEvidence(List<IncidentEvent> events) {
        return events.stream()
                .limit(10)
                .map(ev -> new SelectedEventEvidence(
                        ev.getId(),
                        ev.getEventType().name(),
                        ev.getActorName(),
                        truncate(ev.getMessage(), 240),
                        ev.getCreatedAt()
                ))
                .toList();
    }

    private List<UUID> extractHistoricalIds(IncidentIntelligenceReportView intel) {
        if (intel == null || intel.similarIncidents() == null) return List.of();
        List<UUID> ids = new ArrayList<>();
        for (var match : intel.similarIncidents()) {
            try {
                ids.add(UUID.fromString(match.incidentId()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return ids;
    }

    private String buildTitle(ExperimentFailureType type, String serviceName, String incidentTitle) {
        return "[" + type.name() + "] " + serviceName + " — " + incidentTitle;
    }

    private String buildDescription(
            Incident incident,
            List<AlertRecord> alerts,
            List<ServiceLog> logs,
            IncidentIntelligenceReportView intel,
            ExperimentFailureType type
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Auto-generated from resolved incident ").append(incident.getId())
                .append(" ('").append(incident.getTitle()).append("'). ");
        sb.append("Classified failure mode: ").append(type.name()).append(". ");
        if (!alerts.isEmpty()) {
            sb.append("Correlated alerts observed: ").append(alerts.size()).append(". ");
        }
        if (!logs.isEmpty()) {
            sb.append("Captured log signals: ").append(logs.size()).append(". ");
        }
        if (intel != null && intel.rootCauseCandidates() != null && !intel.rootCauseCandidates().isEmpty()) {
            var top = intel.rootCauseCandidates().get(0);
            sb.append("Top ranked root-cause hypothesis: ")
                    .append(top.serviceName())
                    .append(" — ").append(top.hypothesis())
                    .append(" (score=").append(top.score()).append(").");
        }
        return sb.toString();
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) return null;
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }
}
