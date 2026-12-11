package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.Incident;
import com.liveops.domain.IncidentStatus;
import com.liveops.repository.IncidentRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Component
public class SlaEscalationScheduler {

    private static final List<IncidentStatus> UNRESOLVED_STATUSES =
            List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED, IncidentStatus.INVESTIGATING);

    private final IncidentRepository incidentRepository;
    private final IncidentService incidentService;
    private final AppProperties properties;

    public SlaEscalationScheduler(
            IncidentRepository incidentRepository,
            IncidentService incidentService,
            AppProperties properties
    ) {
        this.incidentRepository = incidentRepository;
        this.incidentService = incidentService;
        this.properties = properties;
    }

    @Scheduled(fixedDelay = 10000)
    public void evaluateSlasAndEscalations() {
        if (!properties.slaSchedulerEnabled()) {
            return;
        }
        evaluateNow();
    }

    public void evaluateNow() {
        Instant now = Instant.now();
        List<Incident> toEscalate = incidentRepository
                .findByStatusAndEscalatedFalseAndAckDueAtBefore(IncidentStatus.OPEN, now);
        for (Incident inc : toEscalate) {
            incidentService.escalateOverdueIncident(inc.getId());
        }

        List<Incident> breached = incidentRepository
                .findByStatusInAndSlaBreachedFalseAndResolveDueAtBefore(UNRESOLVED_STATUSES, now);
        for (Incident inc : breached) {
            incidentService.markSlaBreached(inc.getId());
        }
    }
}
