package com.liveops.modules.telemetry;

import com.liveops.modules.anomaly.BaselineAnomalyService;
import com.liveops.modules.anomaly.BaselineAnomalyService.AnomalyDetectionView;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.telemetry.TelemetryDtos.*;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/telemetry")
public class TelemetryController {

    private final TelemetryService telemetryService;
    private final BaselineAnomalyService anomalyService;

    public TelemetryController(TelemetryService telemetryService, BaselineAnomalyService anomalyService) {
        this.telemetryService = telemetryService;
        this.anomalyService = anomalyService;
    }

    @PostMapping("/metrics")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('INGESTION')")
    public MetricSampleView ingestMetric(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @Valid @RequestBody IngestMetricRequest request
    ) {
        return telemetryService.ingestMetric(principal, request);
    }

    @PostMapping("/metrics/batch")
    @PreAuthorize("hasRole('INGESTION')")
    public ResponseEntity<BatchIngestionResult> ingestMetricBatch(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @Valid @RequestBody BatchMetricRequest request
    ) {
        BatchIngestionResult result = telemetryService.ingestMetricBatch(principal, request);
        HttpStatus status = result.rejectedCount() > 0 ? HttpStatus.MULTI_STATUS : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping("/logs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('INGESTION')")
    public ServiceLogView ingestLog(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @Valid @RequestBody IngestLogRequest request
    ) {
        return telemetryService.ingestLog(principal, request);
    }

    @PostMapping("/logs/batch")
    @PreAuthorize("hasRole('INGESTION')")
    public ResponseEntity<BatchIngestionResult> ingestLogBatch(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @Valid @RequestBody BatchLogRequest request
    ) {
        BatchIngestionResult result = telemetryService.ingestLogBatch(principal, request);
        HttpStatus status = result.rejectedCount() > 0 ? HttpStatus.MULTI_STATUS : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(result);
    }

    @GetMapping("/metrics")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER', 'VIEWER')")
    public List<MetricSampleView> listMetrics(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam UUID serviceId,
            @RequestParam(required = false) String metricName,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return telemetryService.queryMetrics(principal.tenantId(), serviceId, metricName, from, to, limit);
    }

    @GetMapping("/logs")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER', 'VIEWER')")
    public List<ServiceLogView> listLogs(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam UUID serviceId,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return telemetryService.queryLogs(principal.tenantId(), serviceId, level, from, to, limit);
    }

    @GetMapping("/anomalies")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER', 'VIEWER')")
    public List<AnomalyDetectionView> listAnomalies(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam UUID serviceId,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return anomalyService.listForService(principal.tenantId(), serviceId, limit);
    }
}
