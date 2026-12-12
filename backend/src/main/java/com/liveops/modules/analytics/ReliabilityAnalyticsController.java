package com.liveops.modules.analytics;

import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.analytics.AnalyticsDtos.ReliabilityAnalyticsView;
import com.liveops.security.LiveOpsPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analytics")
public class ReliabilityAnalyticsController {

    private final ReliabilityAnalyticsService reliabilityAnalyticsService;

    public ReliabilityAnalyticsController(ReliabilityAnalyticsService reliabilityAnalyticsService) {
        this.reliabilityAnalyticsService = reliabilityAnalyticsService;
    }

    @GetMapping("/reliability")
    public ReliabilityAnalyticsView reliability(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) UUID applicationId,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) IncidentSeverity severity
    ) {
        return reliabilityAnalyticsService.getReliabilityAnalytics(
                principal.tenantId(),
                organizationId,
                from,
                to,
                applicationId,
                serviceId,
                severity
        );
    }
}
