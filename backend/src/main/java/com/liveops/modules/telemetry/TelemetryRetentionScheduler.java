package com.liveops.modules.telemetry;

import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
public class TelemetryRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(TelemetryRetentionScheduler.class);

    public record RetentionResult(
            int deletedMetrics,
            int deletedLogs,
            int deletedAlerts,
            int deletedAnomalies
    ) {}

    private final MetricSampleRepository metricRepository;
    private final ServiceLogRepository logRepository;
    private final AlertRecordRepository alertRepository;
    private final AnomalyDetectionRepository anomalyRepository;
    private final TelemetryProperties properties;

    public TelemetryRetentionScheduler(
            MetricSampleRepository metricRepository,
            ServiceLogRepository logRepository,
            AlertRecordRepository alertRepository,
            AnomalyDetectionRepository anomalyRepository,
            TelemetryProperties properties
    ) {
        this.metricRepository = metricRepository;
        this.logRepository = logRepository;
        this.alertRepository = alertRepository;
        this.anomalyRepository = anomalyRepository;
        this.properties = properties;
    }

    @Scheduled(cron = "0 15 * * * *")
    public void scheduledCleanup() {
        if (!properties.cleanupEnabled()) {
            return;
        }
        RetentionResult result = purgeExpiredTelemetry();
        if (result.deletedMetrics() + result.deletedLogs() + result.deletedAlerts() + result.deletedAnomalies() > 0) {
            log.info("Purged expired telemetry records: {}", result);
        }
    }

    @Transactional
    public RetentionResult purgeExpiredTelemetry() {
        Instant now = Instant.now();
        int metricsDeleted = metricRepository.deleteOlderThan(
                now.minus(Math.max(1, properties.metricRetentionDays()), ChronoUnit.DAYS));
        int logsDeleted = logRepository.deleteOlderThan(
                now.minus(Math.max(1, properties.logRetentionDays()), ChronoUnit.DAYS));
        int alertsDeleted = alertRepository.deleteOlderThan(
                now.minus(Math.max(1, properties.alertRetentionDays()), ChronoUnit.DAYS));
        int anomaliesDeleted = anomalyRepository.deleteOlderThan(
                now.minus(Math.max(1, properties.anomalyRetentionDays()), ChronoUnit.DAYS));
        return new RetentionResult(metricsDeleted, logsDeleted, alertsDeleted, anomaliesDeleted);
    }
}
