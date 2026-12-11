package com.liveops.modules.intelligence;

import com.liveops.modules.intelligence.IntelligenceDtos.*;
import com.liveops.modules.intelligence.MlClientService.ReleaseRiskResponseDto;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class IncidentIntelligenceController {

    private final IncidentIntelligenceService intelligenceService;

    public IncidentIntelligenceController(IncidentIntelligenceService intelligenceService) {
        this.intelligenceService = intelligenceService;
    }

    @GetMapping({"/api/incidents/{incidentId}/intelligence", "/api/v1/incidents/{incidentId}/intelligence"})
    public IncidentIntelligenceReportView getIncidentIntelligence(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return intelligenceService.getOrComputeIntelligence(principal.tenantId(), incidentId, false);
    }

    @PostMapping({"/api/incidents/{incidentId}/intelligence/refresh", "/api/v1/incidents/{incidentId}/intelligence/refresh"})
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentIntelligenceReportView refreshIncidentIntelligence(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return intelligenceService.refreshIntelligence(principal, incidentId);
    }

    @PostMapping({"/api/incidents/{incidentId}/intelligence/feedback", "/api/v1/incidents/{incidentId}/intelligence/feedback"})
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public SimilarityFeedbackView submitFeedback(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody SimilarityFeedbackRequest request
    ) {
        return intelligenceService.submitFeedback(principal, incidentId, request);
    }

    @GetMapping({"/api/intelligence/models", "/api/v1/intelligence/models"})
    public Map<String, Object> modelMetadata() {
        return intelligenceService.getModelMetadata();
    }

    @GetMapping({"/api/intelligence/history", "/api/v1/intelligence/history"})
    public List<IntelligenceHistorySummaryView> history(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return intelligenceService.listHistory(principal.tenantId());
    }

    @PostMapping({"/api/intelligence/release-risk", "/api/v1/intelligence/release-risk", "/api/v1/deployments/risk-score"})
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ReleaseRiskResponseDto evaluateReleaseRisk(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody EvaluateReleaseRiskRequest request
    ) {
        return intelligenceService.evaluateReleaseRisk(principal, request);
    }
}
