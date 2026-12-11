package com.liveops.service;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentStatus;
import com.liveops.domain.OutboxStatus;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.OutboxEventRepository;
import com.liveops.web.dto.OperationsDtos.AnalyticsView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class AnalyticsService {

    private final IncidentRepository incidentRepository;
    private final HealthCheckLogRepository healthLogRepository;
    private final OutboxEventRepository outboxRepository;

    public AnalyticsService(
            IncidentRepository incidentRepository,
            HealthCheckLogRepository healthLogRepository,
            OutboxEventRepository outboxRepository
    ) {
        this.incidentRepository = incidentRepository;
        this.healthLogRepository = healthLogRepository;
        this.outboxRepository = outboxRepository;
    }

    @Transactional(readOnly = true)
    public AnalyticsView getTenantAnalytics(UUID tenantId) {
        List<Incident> incidents = incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);

        long total = incidents.size();
        long open = incidents.stream().filter(i -> i.getStatus() == IncidentStatus.OPEN).count();
        long acked = incidents.stream()
                .filter(i -> i.getStatus() == IncidentStatus.ACKNOWLEDGED || i.getStatus() == IncidentStatus.INVESTIGATING)
                .count();
        long resolved = incidents.stream().filter(i -> i.getStatus() == IncidentStatus.RESOLVED).count();
        long breached = incidents.stream().filter(Incident::isSlaBreached).count();

        double slaCompliance = total == 0 ? 100.0 : ((double) (total - breached) * 100.0) / total;

        double mttaSeconds = incidents.stream()
                .filter(i -> i.getAcknowledgedAt() != null)
                .mapToLong(i -> Math.max(0L, Duration.between(i.getCreatedAt(), i.getAcknowledgedAt()).toSeconds()))
                .average()
                .orElse(0.0);

        double mttrSeconds = incidents.stream()
                .filter(i -> i.getResolvedAt() != null)
                .mapToLong(i -> Math.max(0L, Duration.between(i.getCreatedAt(), i.getResolvedAt()).toSeconds()))
                .average()
                .orElse(0.0);

        long totalAlerts = incidents.stream().mapToLong(Incident::getAlertCount).sum();
        long dedupSaved = Math.max(0L, totalAlerts - total);

        long totalChecks = healthLogRepository.countByTenantId(tenantId);
        long healthyChecks = healthLogRepository.countByTenantIdAndHealthyTrue(tenantId);
        double uptimePercent = totalChecks == 0 ? 100.0 : ((double) healthyChecks * 100.0) / totalChecks;

        long outboxPending = outboxRepository.countByTenantIdAndStatus(tenantId, OutboxStatus.PENDING);
        long outboxPublished = outboxRepository.countByTenantIdAndStatus(tenantId, OutboxStatus.PUBLISHED);
        long outboxFailed = outboxRepository.countByTenantIdAndStatus(tenantId, OutboxStatus.FAILED);

        return new AnalyticsView(
                total,
                open,
                acked,
                resolved,
                breached,
                round2(slaCompliance),
                round2(mttaSeconds),
                round2(mttrSeconds),
                totalAlerts,
                dedupSaved,
                round2(uptimePercent),
                outboxPending,
                outboxPublished,
                outboxFailed
        );
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
