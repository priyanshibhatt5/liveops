package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentSource;
import com.liveops.domain.MonitoredService;
import com.liveops.modules.alerts.AlertDtos.*;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.shared.CorrelationIdFilter;
import com.liveops.modules.shared.ShortLivedStateStore;
import com.liveops.modules.telemetry.TelemetryProperties;
import com.liveops.modules.telemetry.TelemetryService;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.service.BadRequestException;
import com.liveops.service.IncidentService;
import com.liveops.service.NotFoundException;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class AlertIngestionService {

    private static final Instant GO_ZERO_CUTOFF = Instant.EPOCH;
    private static final Duration IDEMPOTENCY_CACHE_TTL = Duration.ofMinutes(15);

    private final AlertRecordRepository alertRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final TelemetryService telemetryService;
    private final IncidentService incidentService;
    private final AuditService auditService;
    private final TelemetryProperties telemetryProperties;
    private final ShortLivedStateStore stateStore;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;
    private final Counter alertsReceivedCounter;
    private final Counter alertsIdempotentDuplicateCounter;

    public AlertIngestionService(
            AlertRecordRepository alertRepository,
            MonitoredServiceRepository serviceRepository,
            TelemetryService telemetryService,
            IncidentService incidentService,
            AuditService auditService,
            TelemetryProperties telemetryProperties,
            ShortLivedStateStore stateStore,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry
    ) {
        this.alertRepository = alertRepository;
        this.serviceRepository = serviceRepository;
        this.telemetryService = telemetryService;
        this.incidentService = incidentService;
        this.auditService = auditService;
        this.telemetryProperties = telemetryProperties;
        this.stateStore = stateStore;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.alertsReceivedCounter = Counter.builder("liveops.telemetry.alerts.received")
                .description("Alerts persisted through telemetry and Alertmanager ingestion")
                .register(meterRegistry);
        this.alertsIdempotentDuplicateCounter = Counter.builder("liveops.telemetry.alerts.duplicates")
                .description("Duplicate alert webhook or API deliveries suppressed idempotently")
                .register(meterRegistry);
    }

    public AlertRecordView ingestApiAlert(
            ApiKeyPrincipal principal,
            String headerIdempotencyKey,
            IngestAlertRequest request
    ) {
        MonitoredService service = telemetryService.validateServiceOwnership(
                principal, request.serviceId(), request.tenantId(), request.applicationId(), new HashMap<>());

        AlertRecordStatus status = parseStatus(request.status(), AlertRecordStatus.FIRING);
        Instant now = Instant.now();
        Instant startsAt = request.startsAt() != null ? request.startsAt() : now;
        Instant endsAt = normalizeEndTime(request.endsAt());

        String alertName = request.alertName().trim();
        Map<String, String> labels = request.labels() != null ? request.labels() : Map.of();
        Map<String, String> annotations = request.annotations() != null ? request.annotations() : Map.of();
        String labelsJson = serializeMap(labels);
        String annotationsJson = serializeMap(annotations);

        String fingerprint = normalizeFingerprint(
                request.fingerprint(),
                service.getId(),
                alertName,
                labelsJson
        );
        IncidentSeverity severity = request.severity() != null
                ? request.severity()
                : mapSeverity(labels);

        String explicitKey = (headerIdempotencyKey != null && !headerIdempotencyKey.isBlank())
                ? headerIdempotencyKey.trim()
                : (request.idempotencyKey() != null && !request.idempotencyKey().isBlank() ? request.idempotencyKey().trim() : null);
        String idempotencyKey = explicitKey != null
                ? prefixKey("api", explicitKey)
                : "api:" + UUID.randomUUID();
        String groupKey = (request.groupKey() != null && !request.groupKey().isBlank())
                ? truncate(request.groupKey(), 200)
                : "svc:" + service.getId();

        return persistAlertIdempotently(
                service.getTenantId(),
                service.getApplicationId(),
                service.getId(),
                idempotencyKey,
                fingerprint,
                groupKey,
                "API_KEY",
                status,
                severity,
                alertName,
                truncate(request.summary() != null ? request.summary().trim() : alertName, 500),
                request.description() != null ? request.description() : request.summary(),
                labelsJson,
                annotationsJson,
                truncate(request.generatorUrl(), 500),
                startsAt,
                endsAt,
                IncidentSource.TELEMETRY_ALERT,
                "api-key:" + principal.keyPrefix()
        );
    }

    public AlertRecordView ingestServiceWebhookAlert(
            MonitoredService service,
            String title,
            String description,
            IncidentSeverity severity,
            String fingerprint
    ) {
        Instant now = Instant.now();
        String effectiveFp = normalizeFingerprint(fingerprint, service.getId(), title, "{}");
        return persistAlertIdempotently(
                service.getTenantId(),
                service.getApplicationId(),
                service.getId(),
                "wh:" + UUID.randomUUID(),
                effectiveFp,
                "svc:" + service.getId(),
                "WEBHOOK",
                AlertRecordStatus.FIRING,
                severity != null ? severity : IncidentSeverity.HIGH,
                truncate(title, 160),
                truncate(title, 500),
                description,
                "{}",
                "{}",
                null,
                now,
                null,
                IncidentSource.WEBHOOK,
                "service-webhook:" + service.getServiceKey()
        );
    }

    public AlertmanagerIngestResponse ingestAlertmanagerWebhook(
            String serviceKey,
            ApiKeyPrincipal keyPrincipal,
            AlertmanagerWebhookRequest payload
    ) {
        if (keyPrincipal == null) {
            throw new AccessDeniedException("Valid ingestion API key (X-LiveOps-Key) is required for Alertmanager webhooks");
        }
        validateAlertmanagerEnvelope(payload);

        MonitoredService primaryService = serviceRepository.findByServiceKey(serviceKey)
                .orElseThrow(() -> new NotFoundException("Unknown service webhook key"));

        boolean tenantMismatch = !keyPrincipal.tenantId().equals(primaryService.getTenantId());
        boolean appMismatch = primaryService.getApplicationId() != null
                && !Objects.equals(keyPrincipal.applicationId(), primaryService.getApplicationId());
        if (tenantMismatch || appMismatch) {
            auditService.record(
                    keyPrincipal.tenantId(),
                    keyPrincipal.keyId(),
                    "api-key:" + keyPrincipal.keyPrefix(),
                    "INGESTION_OWNERSHIP_DENIED",
                    "MONITORED_SERVICE",
                    primaryService.getId().toString(),
                    "X-LiveOps-Key does not own webhook serviceKey " + serviceKey
            );
            throw new AccessDeniedException("API key does not own target webhook service");
        }

        List<PreparedAlert> prepared = prepareAlertmanagerAlerts(
                payload, primaryService.getTenantId(), keyPrincipal.applicationId(), primaryService);

        return executePreparedAlerts(prepared, "api-key:" + keyPrincipal.keyPrefix());
    }

    public AlertmanagerIngestResponse ingestAlertmanagerViaApiKey(
            ApiKeyPrincipal principal,
            AlertmanagerWebhookRequest payload
    ) {
        validateAlertmanagerEnvelope(payload);
        List<PreparedAlert> prepared = prepareAlertmanagerAlerts(
                payload, principal.tenantId(), principal.applicationId(), null);
        return executePreparedAlerts(prepared, "api-key:" + principal.keyPrefix());
    }

    @Transactional(readOnly = true)
    public List<AlertRecordView> listAlerts(UUID tenantId, UUID serviceId, int limit) {
        return listAlerts(tenantId, serviceId, null, null, limit);
    }

    @Transactional(readOnly = true)
    public List<AlertRecordView> listAlerts(
            UUID tenantId,
            UUID serviceId,
            AlertRecordStatus status,
            IncidentSeverity severity,
            int limit
    ) {
        int boundedLimit = Math.max(1, Math.min(200, limit));
        var pageable = PageRequest.of(0, boundedLimit);
        if (serviceId != null) {
            serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                    .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        }
        List<AlertRecord> rows = alertRepository.searchAlerts(tenantId, serviceId, status, severity, pageable);
        return rows.stream().map(r -> toView(r, false)).toList();
    }

    @Transactional(readOnly = true)
    public AlertRecordView getAlert(UUID tenantId, UUID alertId) {
        AlertRecord record = alertRepository.findByIdAndTenantId(alertId, tenantId)
                .orElseThrow(() -> new NotFoundException("Alert record not found"));
        return toView(record, false);
    }

    private void validateAlertmanagerEnvelope(AlertmanagerWebhookRequest payload) {
        if (payload == null) {
            throw new BadRequestException("Alertmanager payload must not be null");
        }
        if (payload.version() != null && !payload.version().isBlank() && !"4".equals(payload.version().trim())) {
            throw new BadRequestException("Unsupported Alertmanager webhook version: " + payload.version());
        }
        parseStatus(payload.status(), null);
        if (payload.alerts() == null || payload.alerts().isEmpty()) {
            throw new BadRequestException("Alertmanager payload must include at least one alert");
        }
        int maxBatch = Math.max(1, telemetryProperties.maxBatchSize());
        if (payload.alerts().size() > maxBatch) {
            throw new BadRequestException("Alertmanager alert batch exceeds maximum of " + maxBatch);
        }
    }

    private List<PreparedAlert> prepareAlertmanagerAlerts(
            AlertmanagerWebhookRequest payload,
            UUID tenantId,
            UUID requiredApplicationId,
            MonitoredService defaultService
    ) {
        List<PreparedAlert> prepared = new ArrayList<>(payload.alerts().size());
        Map<String, String> commonLabels = payload.commonLabels() != null ? payload.commonLabels() : Map.of();
        Map<String, String> commonAnnotations = payload.commonAnnotations() != null ? payload.commonAnnotations() : Map.of();

        for (int i = 0; i < payload.alerts().size(); i++) {
            AlertmanagerAlert alert = payload.alerts().get(i);
            if (alert == null) {
                throw new BadRequestException("Alert entry at index " + i + " must not be null");
            }
            AlertRecordStatus status = parseStatus(
                    alert.status() != null && !alert.status().isBlank() ? alert.status() : payload.status(),
                    null
            );

            Map<String, String> mergedLabels = new TreeMap<>(commonLabels);
            if (alert.labels() != null) {
                mergedLabels.putAll(alert.labels());
            }
            if (mergedLabels.isEmpty()) {
                throw new BadRequestException("Alert entry at index " + i + " must contain labels");
            }

            Map<String, String> mergedAnnotations = new TreeMap<>(commonAnnotations);
            if (alert.annotations() != null) {
                mergedAnnotations.putAll(alert.annotations());
            }

            MonitoredService targetService = resolveTargetService(
                    tenantId, requiredApplicationId, defaultService, mergedLabels, i);

            Instant startsAt = parseAlertmanagerTimestamp(alert.startsAt(), true, i, "startsAt");
            Instant endsAt = normalizeEndTime(parseAlertmanagerTimestamp(alert.endsAt(), false, i, "endsAt"));
            if (status == AlertRecordStatus.RESOLVED && endsAt == null) {
                throw new BadRequestException("Resolved Alertmanager alert at index " + i + " requires endsAt");
            }

            String alertName = truncate(mergedLabels.getOrDefault("alertname", "AlertmanagerAlert").trim(), 160);
            if (alertName.isEmpty()) {
                throw new BadRequestException("alertname label at index " + i + " must not be blank");
            }

            String labelsJson = serializeMap(mergedLabels);
            String annotationsJson = serializeMap(mergedAnnotations);
            String fingerprint = normalizeFingerprint(alert.fingerprint(), targetService.getId(), alertName, labelsJson);
            IncidentSeverity severity = mapSeverity(mergedLabels);

            String summary = truncate(
                    mergedAnnotations.getOrDefault("summary", alertName + " (" + targetService.getName() + ")"),
                    500
            );
            String description = mergedAnnotations.getOrDefault("description", summary);
            String idempotencyKey = "am:" + IngestionApiKeyService.sha256Hex(
                    tenantId + "|" + targetService.getId() + "|" + fingerprint + "|"
                            + status.name() + "|" + startsAt + "|" + (endsAt != null ? endsAt : "")
            );
            String effectiveGroupKey = (payload.groupKey() != null && !payload.groupKey().isBlank())
                    ? truncate(payload.groupKey(), 200)
                    : "svc:" + targetService.getId();

            prepared.add(new PreparedAlert(
                    targetService,
                    idempotencyKey,
                    fingerprint,
                    effectiveGroupKey,
                    status,
                    severity,
                    alertName,
                    summary,
                    description,
                    labelsJson,
                    annotationsJson,
                    truncate(alert.generatorURL(), 500),
                    startsAt,
                    endsAt
            ));
        }
        return prepared;
    }

    private MonitoredService resolveTargetService(
            UUID tenantId,
            UUID requiredApplicationId,
            MonitoredService defaultService,
            Map<String, String> labels,
            int index
    ) {
        String labelServiceKey = labels.get("service_key");
        if (labelServiceKey != null && !labelServiceKey.isBlank()) {
            String trimmedKey = labelServiceKey.trim();
            if (defaultService != null && defaultService.getServiceKey().equals(trimmedKey)) {
                return defaultService;
            }
            MonitoredService resolved = serviceRepository.findByServiceKey(trimmedKey)
                    .orElseThrow(() -> new NotFoundException("Unknown service_key at alert index " + index));
            if (!resolved.getTenantId().equals(tenantId)) {
                auditService.record(
                        tenantId,
                        null,
                        "alertmanager-webhook",
                        "INGESTION_OWNERSHIP_DENIED",
                        "MONITORED_SERVICE",
                        resolved.getId().toString(),
                        "Blocked cross-tenant Alertmanager service_key: " + trimmedKey
                );
                throw new AccessDeniedException("Alert service_key belongs to another organization");
            }
            if (requiredApplicationId != null && !requiredApplicationId.equals(resolved.getApplicationId())) {
                auditService.record(
                        tenantId,
                        null,
                        "alertmanager-webhook",
                        "INGESTION_OWNERSHIP_DENIED",
                        "MONITORED_SERVICE",
                        resolved.getId().toString(),
                        "Blocked cross-application Alertmanager service_key: " + trimmedKey
                );
                throw new AccessDeniedException("Alert service_key does not belong to authenticated application");
            }
            return resolved;
        }

        if (defaultService != null) {
            return defaultService;
        }

        String labelServiceName = labels.get("service");
        if (labelServiceName != null && !labelServiceName.isBlank() && requiredApplicationId != null) {
            return serviceRepository.findByTenantIdAndApplicationIdAndNameIgnoreCase(
                            tenantId, requiredApplicationId, labelServiceName.trim())
                    .orElseThrow(() -> new NotFoundException("Monitored service not found for label service=" + labelServiceName));
        }

        throw new BadRequestException("Alert entry at index " + index + " requires labels.service_key or labels.service");
    }

    private AlertmanagerIngestResponse executePreparedAlerts(List<PreparedAlert> prepared, String actorLabel) {
        List<AlertRecordView> views = new ArrayList<>(prepared.size());
        int processed = 0;
        int duplicates = 0;
        int resolved = 0;

        for (PreparedAlert item : prepared) {
            AlertRecordView view = persistAlertIdempotently(
                    item.service().getTenantId(),
                    item.service().getApplicationId(),
                    item.service().getId(),
                    item.idempotencyKey(),
                    item.fingerprint(),
                    item.groupKey(),
                    "ALERTMANAGER",
                    item.status(),
                    item.severity(),
                    item.alertName(),
                    item.summary(),
                    item.description(),
                    item.labelsJson(),
                    item.annotationsJson(),
                    item.generatorUrl(),
                    item.startsAt(),
                    item.endsAt(),
                    IncidentSource.ALERTMANAGER,
                    actorLabel
            );
            views.add(view);
            if (view.duplicate()) {
                duplicates++;
            } else {
                processed++;
                if (view.status() == AlertRecordStatus.RESOLVED) {
                    resolved++;
                }
            }
        }

        String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
        return new AlertmanagerIngestResponse(
                prepared.size(),
                processed,
                duplicates,
                resolved,
                corrId != null ? corrId : "",
                views
        );
    }

    private AlertRecordView persistAlertIdempotently(
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String idempotencyKey,
            String fingerprint,
            String groupKey,
            String source,
            AlertRecordStatus status,
            IncidentSeverity severity,
            String alertName,
            String summary,
            String description,
            String labelsJson,
            String annotationsJson,
            String generatorUrl,
            Instant startsAt,
            Instant endsAt,
            IncidentSource incidentSource,
            String actorLabel
    ) {
        String cacheKey = "idem:" + tenantId + ":" + idempotencyKey;
        Optional<AlertRecord> existing = alertRepository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey);
        if (existing.isPresent()) {
            stateStore.putIfAbsent(cacheKey, existing.get().getId().toString(), IDEMPOTENCY_CACHE_TTL);
            alertsIdempotentDuplicateCounter.increment();
            return toView(existing.get(), true);
        }

        try {
            AlertRecordView created = requiresNewTx.execute(txStatus -> {
                Instant now = Instant.now();
                AlertRecord record = new AlertRecord(
                        UUID.randomUUID(),
                        tenantId,
                        applicationId,
                        serviceId,
                        null,
                        idempotencyKey,
                        fingerprint,
                        source,
                        status,
                        severity,
                        alertName,
                        summary,
                        description,
                        labelsJson,
                        annotationsJson,
                        generatorUrl,
                        startsAt,
                        endsAt,
                        now
                );
                record.setGroupKey(groupKey);
                alertRepository.saveAndFlush(record);

                UUID incidentId = null;
                if (status == AlertRecordStatus.FIRING) {
                    IncidentView incident = incidentService.ingestAlert(
                            tenantId,
                            serviceId,
                            alertName + (summary != null && !summary.equals(alertName) ? ": " + summary : ""),
                            description,
                            severity,
                            incidentSource,
                            fingerprint,
                            groupKey
                    );
                    incidentId = incident.id();
                } else {
                    incidentId = incidentService.resolveByFingerprint(
                                    tenantId,
                                    fingerprint,
                                    actorLabel,
                                    source + " reported recovery for " + alertName
                            )
                            .map(IncidentView::id)
                            .orElse(null);
                }

                if (incidentId != null) {
                    record.linkIncident(incidentId, now);
                    alertRepository.save(record);
                }

                auditService.record(
                        tenantId,
                        null,
                        actorLabel,
                        source + "_ALERT_" + status.name(),
                        "ALERT_RECORD",
                        record.getId().toString(),
                        "fingerprint=" + fingerprint + ", incidentId=" + incidentId
                );

                stateStore.putIfAbsent(cacheKey, record.getId().toString(), IDEMPOTENCY_CACHE_TTL);
                alertsReceivedCounter.increment();
                return toView(record, false);
            });
            return created;
        } catch (DataIntegrityViolationException concurrentDup) {
            AlertRecord winning = alertRepository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey)
                    .orElseThrow(() -> concurrentDup);
            alertsIdempotentDuplicateCounter.increment();
            return toView(winning, true);
        }
    }

    private AlertRecordStatus parseStatus(String raw, AlertRecordStatus defaultStatus) {
        if (raw == null || raw.isBlank()) {
            if (defaultStatus != null) {
                return defaultStatus;
            }
            throw new BadRequestException("Alert status is required ('firing' or 'resolved')");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("FIRING".equals(normalized)) {
            return AlertRecordStatus.FIRING;
        }
        if ("RESOLVED".equals(normalized)) {
            return AlertRecordStatus.RESOLVED;
        }
        throw new BadRequestException("Unsupported alert status: " + raw);
    }

    private Instant parseAlertmanagerTimestamp(String raw, boolean required, int index, String field) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw new BadRequestException("Alertmanager alert at index " + index + " is missing " + field);
            }
            return null;
        }
        try {
            return OffsetDateTime.parse(raw.trim()).toInstant();
        } catch (Exception ex) {
            try {
                return Instant.parse(raw.trim());
            } catch (Exception inner) {
                throw new BadRequestException("Invalid timestamp for " + field + " at alert index " + index);
            }
        }
    }

    private Instant normalizeEndTime(Instant endsAt) {
        if (endsAt == null || endsAt.isBefore(GO_ZERO_CUTOFF) || endsAt.equals(GO_ZERO_CUTOFF)) {
            return null;
        }
        return endsAt;
    }

    private IncidentSeverity mapSeverity(Map<String, String> labels) {
        String raw = labels.getOrDefault("severity", "high").trim().toLowerCase(Locale.ROOT);
        return switch (raw) {
            case "critical", "page", "p1", "fatal" -> IncidentSeverity.CRITICAL;
            case "warning", "warn", "medium", "p3" -> IncidentSeverity.MEDIUM;
            case "low", "info", "p4" -> IncidentSeverity.LOW;
            default -> IncidentSeverity.HIGH;
        };
    }

    private String normalizeFingerprint(String candidate, UUID serviceId, String alertName, String labelsJson) {
        if (candidate != null && !candidate.isBlank()) {
            String trimmed = candidate.trim();
            return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
        }
        return "fp_" + IngestionApiKeyService.sha256Hex(serviceId + "|" + alertName + "|" + labelsJson).substring(0, 32);
    }

    private String prefixKey(String prefix, String key) {
        String full = prefix + ":" + key;
        return full.length() > 160 ? prefix + ":" + IngestionApiKeyService.sha256Hex(key) : full;
    }

    private String serializeMap(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(new TreeMap<>(values));
        } catch (Exception ex) {
            throw new BadRequestException("Failed to serialize alert metadata");
        }
    }

    private String truncate(String val, int max) {
        if (val == null) return null;
        String trimmed = val.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private AlertRecordView toView(AlertRecord entity, boolean duplicate) {
        return new AlertRecordView(
                entity.getId(),
                entity.getTenantId(),
                entity.getApplicationId(),
                entity.getServiceId(),
                entity.getIncidentId(),
                entity.getIdempotencyKey(),
                entity.getFingerprint(),
                entity.getGroupKey(),
                entity.getSource(),
                entity.getStatus(),
                entity.getSeverity(),
                entity.getAlertName(),
                entity.getSummary(),
                entity.getDescription(),
                entity.getLabelsJson(),
                entity.getAnnotationsJson(),
                entity.getGeneratorUrl(),
                entity.getStartsAt(),
                entity.getEndsAt(),
                entity.getReceivedAt(),
                duplicate
        );
    }

    private record PreparedAlert(
            MonitoredService service,
            String idempotencyKey,
            String fingerprint,
            String groupKey,
            AlertRecordStatus status,
            IncidentSeverity severity,
            String alertName,
            String summary,
            String description,
            String labelsJson,
            String annotationsJson,
            String generatorUrl,
            Instant startsAt,
            Instant endsAt
    ) {}
}
