package com.liveops.modules.anomaly;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentSource;
import com.liveops.domain.MonitoredService;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.intelligence.MlClientService;
import com.liveops.modules.intelligence.MlClientService.*;
import com.liveops.modules.telemetry.MetricSample;
import com.liveops.modules.telemetry.MetricSampleRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.service.IncidentService;
import com.liveops.service.NotFoundException;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class BaselineAnomalyService {

    public static final int MIN_BASELINE_SAMPLES = 10;
    public static final String DETECTOR_TYPE = "BASELINE_ZSCORE_FALLBACK";
    public static final String MODEL_VERSION = "fallback-zscore-v1";

    public record AnomalyDetectionView(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double anomalyScore,
            boolean isAnomaly,
            double confidence,
            String detectorType,
            String modelVersion,
            String contributingFeaturesJson,
            boolean fallbackUsed,
            Instant detectedAt
    ) {}

    private final AnomalyDetectionRepository anomalyRepository;
    private final MetricSampleRepository metricRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final AlertRecordRepository alertRepository;
    private final IncidentService incidentService;
    private final ObjectMapper objectMapper;
    private final MlClientService mlClientService;

    public BaselineAnomalyService(
            AnomalyDetectionRepository anomalyRepository,
            MetricSampleRepository metricRepository,
            MonitoredServiceRepository serviceRepository,
            AlertRecordRepository alertRepository,
            IncidentService incidentService,
            ObjectMapper objectMapper
    ) {
        this(anomalyRepository, metricRepository, serviceRepository, alertRepository, incidentService, objectMapper, null);
    }

    @Autowired
    public BaselineAnomalyService(
            AnomalyDetectionRepository anomalyRepository,
            MetricSampleRepository metricRepository,
            MonitoredServiceRepository serviceRepository,
            AlertRecordRepository alertRepository,
            IncidentService incidentService,
            ObjectMapper objectMapper,
            MlClientService mlClientService
    ) {
        this.anomalyRepository = anomalyRepository;
        this.metricRepository = metricRepository;
        this.serviceRepository = serviceRepository;
        this.alertRepository = alertRepository;
        this.incidentService = incidentService;
        this.objectMapper = objectMapper;
        this.mlClientService = mlClientService;
    }

    /**
     * Evaluates the latest metric observation against recent historical samples using
     * a deterministic Z-score baseline fallback until the Phase 4 ML service is attached.
     * Skips scoring when fewer than {@link #MIN_BASELINE_SAMPLES} prior points exist.
     */
    @Transactional
    public Optional<AnomalyDetectionView> evaluateMetric(
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double observedValue,
            Instant observedAt,
            boolean persistNormalResult
    ) {
        List<MetricSample> recent = metricRepository
                .findTop50ByTenantIdAndServiceIdAndMetricNameOrderByRecordedAtDesc(tenantId, serviceId, metricName);
        if (recent.size() < MIN_BASELINE_SAMPLES) {
            return Optional.empty();
        }

        if (mlClientService != null && mlClientService.isMlEnabled() && recent.size() >= 20) {
            Optional<AnomalyDetectionView> mlResult = tryMlAnomalyDetection(
                    tenantId, applicationId, serviceId, metricName, observedValue, observedAt, recent, persistNormalResult);
            if (mlResult.isPresent() || !persistNormalResult) {
                if (mlResult.isPresent()) {
                    return mlResult;
                }
            }
        }

        double sum = 0.0;
        for (MetricSample sample : recent) {
            sum += sample.getMetricValue();
        }
        double mean = sum / recent.size();

        double sqDiffSum = 0.0;
        for (MetricSample sample : recent) {
            double diff = sample.getMetricValue() - mean;
            sqDiffSum += diff * diff;
        }
        double variance = sqDiffSum / Math.max(1, recent.size() - 1);
        double stdDev = Math.sqrt(variance);
        double effectiveStdDev = Math.max(stdDev, 1e-6);
        double zScore = Math.abs(observedValue - mean) / effectiveStdDev;
        boolean isAnomaly = zScore >= 3.0 && Math.abs(observedValue - mean) > 1e-3;

        if (!isAnomaly && !persistNormalResult) {
            return Optional.empty();
        }

        double confidence = Math.min(0.95, 0.50 + Math.min(recent.size(), 50) / 110.0);
        String featuresJson = serializeFeatures(Map.of(
                "observedValue", round4(observedValue),
                "baselineMean", round4(mean),
                "baselineStdDev", round4(stdDev),
                "zScore", round4(zScore),
                "sampleCount", recent.size(),
                "reason", isAnomaly ? "Metric deviates >= 3.0 stdDev from rolling baseline" : "Within baseline range"
        ));

        AnomalyDetection saved = anomalyRepository.save(new AnomalyDetection(
                UUID.randomUUID(),
                tenantId,
                applicationId,
                serviceId,
                metricName,
                round4(zScore),
                isAnomaly,
                round4(confidence),
                DETECTOR_TYPE,
                MODEL_VERSION,
                featuresJson,
                true,
                observedAt != null ? observedAt : Instant.now()
        ));

        if (isAnomaly) {
            triggerAnomalyAlertAndIncident(tenantId, applicationId, serviceId, metricName, observedValue, zScore, saved);
        }

        return Optional.of(toView(saved));
    }

    private Optional<AnomalyDetectionView> tryMlAnomalyDetection(
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double observedValue,
            Instant observedAt,
            List<MetricSample> recent,
            boolean persistNormalResult
    ) {
        Instant effectiveTime = observedAt != null ? observedAt : Instant.now();
        List<HistoryPointDto> historyPoints = recent.stream()
                .map(s -> new HistoryPointDto(
                        s.getMetricValue(),
                        s.getRecordedAt() != null ? s.getRecordedAt().toString() : null,
                        s.getMetricName()))
                .toList();

        java.util.Map<String, Double> auxFeatures = new java.util.LinkedHashMap<>();
        List<String> siblingMetrics = metricRepository.findDistinctMetricNames(tenantId, serviceId);
        for (String sibling : siblingMetrics) {
            if (sibling.equalsIgnoreCase(metricName) || auxFeatures.size() >= 6) {
                continue;
            }
            List<MetricSample> latest = metricRepository
                    .findTop50ByTenantIdAndServiceIdAndMetricNameOrderByRecordedAtDesc(tenantId, serviceId, sibling);
            if (!latest.isEmpty()) {
                auxFeatures.put(sibling, latest.getFirst().getMetricValue());
            }
        }

        String correlationId = MDC.get("correlationId");
        AnomalyDetectRequestDto mlReq = new AnomalyDetectRequestDto(
                correlationId != null ? correlationId : UUID.randomUUID().toString(),
                tenantId.toString(),
                serviceId.toString(),
                metricName,
                recent.getFirst().getUnit(),
                historyPoints,
                new HistoryPointDto(observedValue, effectiveTime.toString(), metricName),
                auxFeatures
        );

        Optional<AnomalyDetectResponseDto> maybeRes = mlClientService.detectAnomaly(mlReq);
        if (maybeRes.isEmpty() || maybeRes.get().insufficientData()) {
            return Optional.empty();
        }

        AnomalyDetectResponseDto mlRes = maybeRes.get();
        if (!mlRes.isAnomaly() && !persistNormalResult) {
            return Optional.empty();
        }

        String featuresJson = serializeFeatures(Map.of(
                "observedValue", round4(observedValue),
                "message", mlRes.message() != null ? mlRes.message() : "",
                "contributingFeatures", mlRes.contributingFeatures() != null ? mlRes.contributingFeatures() : List.of(),
                "sampleCount", recent.size()
        ));

        AnomalyDetection saved = anomalyRepository.save(new AnomalyDetection(
                UUID.randomUUID(),
                tenantId,
                applicationId,
                serviceId,
                metricName,
                round4(mlRes.anomalyScore()),
                mlRes.isAnomaly(),
                round4(mlRes.confidence()),
                mlRes.detectorType() != null ? mlRes.detectorType() : "ISOLATION_FOREST_ML",
                mlRes.modelVersion() != null ? mlRes.modelVersion() : "ml-v1.0.0",
                featuresJson,
                mlRes.fallbackUsed(),
                effectiveTime
        ));

        if (mlRes.isAnomaly()) {
            triggerAnomalyAlertAndIncident(
                    tenantId, applicationId, serviceId, metricName, observedValue, mlRes.anomalyScore(), saved);
        }
        return Optional.of(toView(saved));
    }

    private void triggerAnomalyAlertAndIncident(
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double observedValue,
            double zScore,
            AnomalyDetection anomaly
    ) {
        IncidentSeverity severity = zScore >= 5.0 ? IncidentSeverity.CRITICAL : IncidentSeverity.HIGH;
        String fingerprint = "anomaly:" + serviceId + ":" + metricName;
        String groupKey = "svc:" + serviceId;
        String title = "Anomaly detected on " + metricName + " (z=" + round4(zScore) + ")";
        String desc = "Observed value " + round4(observedValue) + " exceeded rolling baseline (" + MODEL_VERSION + ")";

        IncidentView incident = incidentService.ingestAlert(
                tenantId,
                serviceId,
                title,
                desc,
                severity,
                IncidentSource.ANOMALY_DETECTION,
                fingerprint,
                groupKey
        );

        AlertRecord alert = new AlertRecord(
                UUID.randomUUID(),
                tenantId,
                applicationId,
                serviceId,
                incident.id(),
                "anomaly:" + anomaly.getId(),
                fingerprint,
                "ANOMALY_DETECTION",
                AlertRecordStatus.FIRING,
                severity,
                metricName + "_anomaly",
                title,
                desc,
                "{\"metric\":\"" + metricName + "\"}",
                anomaly.getContributingFeaturesJson(),
                null,
                anomaly.getDetectedAt(),
                null,
                Instant.now()
        );
        alert.setGroupKey(groupKey);
        alertRepository.save(alert);
    }

    @Transactional
    public Optional<AnomalyDetectionView> evaluateLatestForService(UUID tenantId, UUID serviceId, String metricName) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        List<MetricSample> recent = metricRepository
                .findTop50ByTenantIdAndServiceIdAndMetricNameOrderByRecordedAtDesc(tenantId, serviceId, metricName);
        if (recent.size() < MIN_BASELINE_SAMPLES || service.getApplicationId() == null) {
            return Optional.empty();
        }
        MetricSample latest = recent.getFirst();
        return evaluateMetric(
                tenantId,
                service.getApplicationId(),
                serviceId,
                metricName,
                latest.getMetricValue(),
                latest.getRecordedAt(),
                true
        );
    }

    @Transactional(readOnly = true)
    public List<AnomalyDetectionView> listForService(UUID tenantId, UUID serviceId, int limit) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        int boundedLimit = Math.max(1, Math.min(200, limit));
        return anomalyRepository.findByTenantIdAndServiceIdOrderByDetectedAtDesc(
                        tenantId, serviceId, PageRequest.of(0, boundedLimit))
                .stream()
                .map(this::toView)
                .toList();
    }

    private String serializeFeatures(Map<String, Object> features) {
        try {
            return objectMapper.writeValueAsString(features);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private double round4(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private AnomalyDetectionView toView(AnomalyDetection entity) {
        return new AnomalyDetectionView(
                entity.getId(),
                entity.getTenantId(),
                entity.getApplicationId(),
                entity.getServiceId(),
                entity.getMetricName(),
                entity.getAnomalyScore(),
                entity.isAnomaly(),
                entity.getConfidence(),
                entity.getDetectorType(),
                entity.getModelVersion(),
                entity.getContributingFeaturesJson(),
                entity.isFallbackUsed(),
                entity.getDetectedAt()
        );
    }
}
