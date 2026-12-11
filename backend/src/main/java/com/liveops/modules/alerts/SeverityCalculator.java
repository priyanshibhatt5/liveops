package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.MonitoredService;
import org.springframework.stereotype.Component;

@Component
public class SeverityCalculator {

    public IncidentSeverity calculate(
            IncidentSeverity baseSeverity,
            MonitoredService service,
            int blastRadiusImpactCount,
            int existingAlertCount
    ) {
        int rank = toRank(baseSeverity != null ? baseSeverity : IncidentSeverity.HIGH);

        if (service != null && "CRITICAL_PATH".equalsIgnoreCase(service.getTier()) && rank == 1) {
            rank = 2;
        }
        if ((blastRadiusImpactCount >= 2 || existingAlertCount >= 3) && rank < 3) {
            rank = 3;
        }
        if (blastRadiusImpactCount >= 3 && existingAlertCount >= 3 && rank < 4) {
            rank = 4;
        }

        return fromRank(rank);
    }

    public IncidentSeverity max(IncidentSeverity a, IncidentSeverity b) {
        if (a == null) return b != null ? b : IncidentSeverity.HIGH;
        if (b == null) return a;
        return toRank(a) >= toRank(b) ? a : b;
    }

    private int toRank(IncidentSeverity severity) {
        return switch (severity) {
            case LOW -> 1;
            case MEDIUM -> 2;
            case HIGH -> 3;
            case CRITICAL -> 4;
        };
    }

    private IncidentSeverity fromRank(int rank) {
        return switch (rank) {
            case 4 -> IncidentSeverity.CRITICAL;
            case 3 -> IncidentSeverity.HIGH;
            case 2 -> IncidentSeverity.MEDIUM;
            default -> IncidentSeverity.LOW;
        };
    }
}
