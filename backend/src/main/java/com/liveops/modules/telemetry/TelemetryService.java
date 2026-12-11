package com.liveops.modules.telemetry;

import com.liveops.domain.MonitoredService;
import com.liveops.modules.anomaly.BaselineAnomalyService;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.shared.CorrelationIdFilter;
import com.liveops.modules.telemetry.ServiceLog.LogLevel;
import com.liveops.modules.telemetry.TelemetryDtos.*;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class TelemetryService {

    private static final Pattern METRIC_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_.:/-]{1,120}$");
    private static final Pattern UNIT_PATTERN = Pattern.compile("^[a-zA-Z0-9_%/-]{1,32}$");
    private static final Pattern LABEL_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_.-]{1,64}$");
    private static final Set<String> ALLOWED_UNITS = Set.of(
            "ms", "s", "seconds", "percent", "%", "ratio", "rps", "count",
            "bytes", "kb", "mb", "gb", "ops", "connections", "none"
    );
    private static final int MAX_LABELS = 20;
    private static final int MAX_LABEL_VALUE_LENGTH = 256;
    private static final int MAX_LABELS_JSON_BYTES = 4096;
    private static final int MAX_LOG_ATTRIBUTES = 32;
    private static final int MAX_LOG_ATTRIBUTES_JSON_BYTES = 16384;
    private static final int JDBC_CHUNK_SIZE = 100;
    private static final Duration MAX_PAST_AGE = Duration.ofDays(90);
    private static final Duration MAX_FUTURE_SKEW = Duration.ofMinutes(10);

    private final MonitoredServiceRepository serviceRepository;
    private final MetricSampleRepository metricRepository;
    private final ServiceLogRepository logRepository;
    private final BaselineAnomalyService anomalyService;
    private final AuditService auditService;
    private final TelemetryProperties properties;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public TelemetryService(
            MonitoredServiceRepository serviceRepository,
            MetricSampleRepository metricRepository,
            ServiceLogRepository logRepository,
            BaselineAnomalyService anomalyService,
            AuditService auditService,
            TelemetryProperties properties,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.serviceRepository = serviceRepository;
        this.metricRepository = metricRepository;
        this.logRepository = logRepository;
        this.anomalyService = anomalyService;
        this.auditService = auditService;
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public MetricSampleView ingestMetric(ApiKeyPrincipal principal, IngestMetricRequest request) {
        Instant now = Instant.now();
        MonitoredService service = validateServiceOwnership(
                principal, request.serviceId(), request.tenantId(), request.applicationId(), new HashMap<>());
        MetricSample sample = validateAndBuildMetric(principal, service, request, now);
        metricRepository.save(sample);

        anomalyService.evaluateMetric(
                principal.tenantId(),
                principal.applicationId(),
                service.getId(),
                sample.getMetricName(),
                sample.getMetricValue(),
                sample.getRecordedAt(),
                false
        );

        return toMetricView(sample);
    }

    @Transactional
    public BatchIngestionResult ingestMetricBatch(ApiKeyPrincipal principal, BatchMetricRequest request) {
        int maxBatch = Math.max(1, properties.maxBatchSize());
        if (request.items() == null || request.items().isEmpty()) {
            throw new BadRequestException("Metric batch items must not be empty");
        }
        if (request.items().size() > maxBatch) {
            throw new BadRequestException("Metric batch size exceeds limit of " + maxBatch);
        }

        Instant now = Instant.now();
        Map<UUID, MonitoredService> serviceCache = new HashMap<>();
        List<MetricSample> validSamples = new ArrayList<>(Math.min(request.items().size(), JDBC_CHUNK_SIZE));
        List<UUID> acceptedIds = new ArrayList<>();
        List<BatchItemError> errors = new ArrayList<>();
        int ownershipFailures = 0;
        int notFoundFailures = 0;

        for (int i = 0; i < request.items().size(); i++) {
            IngestMetricRequest item = request.items().get(i);
            if (item == null) {
                errors.add(new BatchItemError(i, "Batch item must not be null"));
                continue;
            }
            try {
                MonitoredService service = validateServiceOwnership(
                        principal, item.serviceId(), item.tenantId(), item.applicationId(), serviceCache);
                MetricSample sample = validateAndBuildMetric(principal, service, item, now);
                validSamples.add(sample);
                acceptedIds.add(sample.getId());
            } catch (AccessDeniedException ex) {
                ownershipFailures++;
                errors.add(new BatchItemError(i, ex.getMessage()));
            } catch (NotFoundException ex) {
                notFoundFailures++;
                errors.add(new BatchItemError(i, ex.getMessage()));
            } catch (BadRequestException ex) {
                errors.add(new BatchItemError(i, ex.getMessage()));
            }
        }

        if (acceptedIds.isEmpty()) {
            if (ownershipFailures == request.items().size()) {
                throw new AccessDeniedException(errors.getFirst().message());
            }
            if (notFoundFailures == request.items().size()) {
                throw new NotFoundException(errors.getFirst().message());
            }
            throw new BadRequestException(errors.getFirst().message());
        }

        batchInsertMetrics(validSamples);

        return new BatchIngestionResult(
                request.items().size(),
                acceptedIds.size(),
                errors.size(),
                acceptedIds,
                errors,
                currentCorrelationId()
        );
    }

    @Transactional
    public ServiceLogView ingestLog(ApiKeyPrincipal principal, IngestLogRequest request) {
        Instant now = Instant.now();
        MonitoredService service = validateServiceOwnership(
                principal, request.serviceId(), request.tenantId(), request.applicationId(), new HashMap<>());
        ServiceLog entry = validateAndBuildLog(principal, service, request, now);
        logRepository.save(entry);
        return toLogView(entry);
    }

    @Transactional
    public BatchIngestionResult ingestLogBatch(ApiKeyPrincipal principal, BatchLogRequest request) {
        int maxBatch = Math.max(1, properties.maxBatchSize());
        if (request.items() == null || request.items().isEmpty()) {
            throw new BadRequestException("Log batch items must not be empty");
        }
        if (request.items().size() > maxBatch) {
            throw new BadRequestException("Log batch size exceeds limit of " + maxBatch);
        }

        Instant now = Instant.now();
        Map<UUID, MonitoredService> serviceCache = new HashMap<>();
        List<ServiceLog> validLogs = new ArrayList<>(Math.min(request.items().size(), JDBC_CHUNK_SIZE));
        List<UUID> acceptedIds = new ArrayList<>();
        List<BatchItemError> errors = new ArrayList<>();
        int ownershipFailures = 0;
        int notFoundFailures = 0;

        for (int i = 0; i < request.items().size(); i++) {
            IngestLogRequest item = request.items().get(i);
            if (item == null) {
                errors.add(new BatchItemError(i, "Batch item must not be null"));
                continue;
            }
            try {
                MonitoredService service = validateServiceOwnership(
                        principal, item.serviceId(), item.tenantId(), item.applicationId(), serviceCache);
                ServiceLog entry = validateAndBuildLog(principal, service, item, now);
                validLogs.add(entry);
                acceptedIds.add(entry.getId());
            } catch (AccessDeniedException ex) {
                ownershipFailures++;
                errors.add(new BatchItemError(i, ex.getMessage()));
            } catch (NotFoundException ex) {
                notFoundFailures++;
                errors.add(new BatchItemError(i, ex.getMessage()));
            } catch (BadRequestException ex) {
                errors.add(new BatchItemError(i, ex.getMessage()));
            }
        }

        if (acceptedIds.isEmpty()) {
            if (ownershipFailures == request.items().size()) {
                throw new AccessDeniedException(errors.getFirst().message());
            }
            if (notFoundFailures == request.items().size()) {
                throw new NotFoundException(errors.getFirst().message());
            }
            throw new BadRequestException(errors.getFirst().message());
        }

        batchInsertLogs(validLogs);

        return new BatchIngestionResult(
                request.items().size(),
                acceptedIds.size(),
                errors.size(),
                acceptedIds,
                errors,
                currentCorrelationId()
        );
    }

    @Transactional(readOnly = true)
    public List<MetricSampleView> queryMetrics(
            UUID tenantId,
            UUID serviceId,
            String metricName,
            Instant from,
            Instant to,
            int limit
    ) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        Instant end = to != null ? to : Instant.now();
        Instant start = from != null ? from : end.minus(Duration.ofHours(24));
        if (start.isAfter(end)) {
            throw new BadRequestException("'from' must not be after 'to'");
        }
        int boundedLimit = Math.max(1, Math.min(500, limit));
        var pageable = PageRequest.of(0, boundedLimit);

        List<MetricSample> rows = (metricName != null && !metricName.isBlank())
                ? metricRepository.findByTenantIdAndServiceIdAndMetricNameAndRecordedAtBetweenOrderByRecordedAtDesc(
                        tenantId, serviceId, metricName.trim(), start, end, pageable)
                : metricRepository.findByTenantIdAndServiceIdAndRecordedAtBetweenOrderByRecordedAtDesc(
                        tenantId, serviceId, start, end, pageable);
        return rows.stream().map(this::toMetricView).toList();
    }

    @Transactional(readOnly = true)
    public List<ServiceLogView> queryLogs(
            UUID tenantId,
            UUID serviceId,
            String level,
            Instant from,
            Instant to,
            int limit
    ) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        Instant end = to != null ? to : Instant.now();
        Instant start = from != null ? from : end.minus(Duration.ofHours(24));
        if (start.isAfter(end)) {
            throw new BadRequestException("'from' must not be after 'to'");
        }
        int boundedLimit = Math.max(1, Math.min(500, limit));
        var pageable = PageRequest.of(0, boundedLimit);

        List<ServiceLog> rows;
        if (level != null && !level.isBlank()) {
            LogLevel parsedLevel = parseLogLevel(level);
            rows = logRepository.findByTenantIdAndServiceIdAndLevelAndLoggedAtBetweenOrderByLoggedAtDesc(
                    tenantId, serviceId, parsedLevel, start, end, pageable);
        } else {
            rows = logRepository.findByTenantIdAndServiceIdAndLoggedAtBetweenOrderByLoggedAtDesc(
                    tenantId, serviceId, start, end, pageable);
        }
        return rows.stream().map(this::toLogView).toList();
    }

    @Transactional(readOnly = true)
    public List<String> listMetricNames(UUID tenantId, UUID serviceId) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        return metricRepository.findDistinctMetricNames(tenantId, serviceId);
    }

    /**
     * Validates that an API-key caller owns both the claimed identifiers (if supplied)
     * and the target monitored service within the key's organization and application.
     */
    public MonitoredService validateServiceOwnership(
            ApiKeyPrincipal principal,
            UUID serviceId,
            UUID claimedTenantId,
            UUID claimedApplicationId,
            Map<UUID, MonitoredService> serviceCache
    ) {
        if (claimedTenantId != null && !claimedTenantId.equals(principal.tenantId())) {
            recordOwnershipDenial(principal, serviceId, "Claimed tenantId does not match authenticated key tenant");
            throw new AccessDeniedException("Tenant mismatch for ingestion API key");
        }
        if (claimedApplicationId != null && !claimedApplicationId.equals(principal.applicationId())) {
            recordOwnershipDenial(principal, serviceId, "Claimed applicationId does not match authenticated key application");
            throw new AccessDeniedException("Application mismatch for ingestion API key");
        }
        if (serviceId == null) {
            throw new BadRequestException("serviceId is required");
        }

        MonitoredService service = serviceCache.computeIfAbsent(serviceId,
                id -> serviceRepository.findById(id).orElse(null));
        if (service == null) {
            throw new NotFoundException("Monitored service not found: " + serviceId);
        }
        if (!service.getTenantId().equals(principal.tenantId())) {
            recordOwnershipDenial(principal, serviceId, "Attempted cross-tenant telemetry ingestion");
            throw new AccessDeniedException("Service does not belong to authenticated organization");
        }
        if (service.getApplicationId() == null || !service.getApplicationId().equals(principal.applicationId())) {
            recordOwnershipDenial(principal, serviceId, "Service does not belong to authenticated application");
            throw new AccessDeniedException("Service does not belong to authenticated application");
        }
        return service;
    }

    private void recordOwnershipDenial(ApiKeyPrincipal principal, UUID serviceId, String detail) {
        auditService.record(
                principal.tenantId(),
                principal.keyId(),
                "api-key:" + principal.keyPrefix(),
                "INGESTION_OWNERSHIP_DENIED",
                "MONITORED_SERVICE",
                serviceId != null ? serviceId.toString() : null,
                detail
        );
    }

    private MetricSample validateAndBuildMetric(
            ApiKeyPrincipal principal,
            MonitoredService service,
            IngestMetricRequest request,
            Instant now
    ) {
        if (request.metricName() == null || !METRIC_NAME_PATTERN.matcher(request.metricName().trim()).matches()) {
            throw new BadRequestException("Invalid metricName format");
        }
        if (request.value() == null || !Double.isFinite(request.value())) {
            throw new BadRequestException("Metric value must be a finite number");
        }
        if (request.unit() == null || request.unit().isBlank()) {
            throw new BadRequestException("Metric unit is required");
        }
        String normalizedUnit = request.unit().trim().toLowerCase(Locale.ROOT);
        if (!UNIT_PATTERN.matcher(normalizedUnit).matches() || !ALLOWED_UNITS.contains(normalizedUnit)) {
            throw new BadRequestException("Unsupported metric unit: " + request.unit());
        }

        Instant recordedAt = validateEventTimestamp(request.recordedAt(), now, "recordedAt");
        String labelsJson = serializeLabels(request.labels());

        return new MetricSample(
                UUID.randomUUID(),
                principal.tenantId(),
                principal.applicationId(),
                service.getId(),
                request.metricName().trim(),
                request.value(),
                normalizedUnit,
                labelsJson,
                recordedAt,
                now
        );
    }

    private ServiceLog validateAndBuildLog(
            ApiKeyPrincipal principal,
            MonitoredService service,
            IngestLogRequest request,
            Instant now
    ) {
        LogLevel level = parseLogLevel(request.level());
        if (request.message() == null || request.message().isBlank()) {
            throw new BadRequestException("Log message must not be blank");
        }
        if (request.message().length() > 16000) {
            throw new BadRequestException("Log message exceeds 16000 characters");
        }
        String traceId = request.traceId() != null ? request.traceId().trim() : null;
        if (traceId != null && traceId.length() > 128) {
            throw new BadRequestException("traceId exceeds 128 characters");
        }
        String spanId = request.spanId() != null ? request.spanId().trim() : null;
        if (spanId != null && spanId.length() > 64) {
            throw new BadRequestException("spanId exceeds 64 characters");
        }

        Instant loggedAt = validateEventTimestamp(request.loggedAt(), now, "loggedAt");
        String attributesJson = serializeAttributes(request.attributes());

        return new ServiceLog(
                UUID.randomUUID(),
                principal.tenantId(),
                principal.applicationId(),
                service.getId(),
                level,
                request.message().trim(),
                traceId != null && !traceId.isEmpty() ? traceId : null,
                spanId != null && !spanId.isEmpty() ? spanId : null,
                attributesJson,
                loggedAt,
                now
        );
    }

    private LogLevel parseLogLevel(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("Log level is required");
        }
        try {
            return LogLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Unsupported log level: " + raw);
        }
    }

    private Instant validateEventTimestamp(Instant candidate, Instant now, String fieldName) {
        if (candidate == null) {
            return now;
        }
        if (candidate.isAfter(now.plus(MAX_FUTURE_SKEW))) {
            throw new BadRequestException(fieldName + " cannot be more than 10 minutes in the future");
        }
        if (candidate.isBefore(now.minus(MAX_PAST_AGE))) {
            throw new BadRequestException(fieldName + " cannot be older than 90 days");
        }
        return candidate;
    }

    private String serializeLabels(Map<String, String> labels) {
        if (labels == null || labels.isEmpty()) {
            return "{}";
        }
        if (labels.size() > MAX_LABELS) {
            throw new BadRequestException("Too many metric labels (max " + MAX_LABELS + ")");
        }
        Map<String, String> normalized = new TreeMap<>();
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            String key = entry.getKey() != null ? entry.getKey().trim() : "";
            String value = entry.getValue() != null ? entry.getValue().trim() : "";
            if (!LABEL_KEY_PATTERN.matcher(key).matches()) {
                throw new BadRequestException("Invalid label key: " + key);
            }
            if (value.length() > MAX_LABEL_VALUE_LENGTH) {
                throw new BadRequestException("Label value exceeds " + MAX_LABEL_VALUE_LENGTH + " characters");
            }
            normalized.put(key, value);
        }
        try {
            String json = objectMapper.writeValueAsString(normalized);
            if (json.length() > MAX_LABELS_JSON_BYTES) {
                throw new BadRequestException("Serialized labels exceed " + MAX_LABELS_JSON_BYTES + " bytes");
            }
            return json;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BadRequestException("Failed to serialize metric labels");
        }
    }

    private String serializeAttributes(Map<String, Object> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return "{}";
        }
        if (attributes.size() > MAX_LOG_ATTRIBUTES) {
            throw new BadRequestException("Too many log attributes (max " + MAX_LOG_ATTRIBUTES + ")");
        }
        for (String key : attributes.keySet()) {
            if (key == null || !LABEL_KEY_PATTERN.matcher(key.trim()).matches()) {
                throw new BadRequestException("Invalid log attribute key: " + key);
            }
        }
        try {
            String json = objectMapper.writeValueAsString(new TreeMap<>(attributes));
            if (json.length() > MAX_LOG_ATTRIBUTES_JSON_BYTES) {
                throw new BadRequestException("Serialized log attributes exceed " + MAX_LOG_ATTRIBUTES_JSON_BYTES + " bytes");
            }
            return json;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BadRequestException("Failed to serialize log attributes");
        }
    }

    private void batchInsertMetrics(List<MetricSample> rows) {
        final String sql = """
                INSERT INTO metric_samples
                (id, tenant_id, application_id, service_id, metric_name, metric_value, unit, labels_json, recorded_at, ingested_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        for (int start = 0; start < rows.size(); start += JDBC_CHUNK_SIZE) {
            List<MetricSample> chunk = rows.subList(start, Math.min(rows.size(), start + JDBC_CHUNK_SIZE));
            jdbcTemplate.batchUpdate(sql, chunk, chunk.size(), (ps, row) -> {
                ps.setObject(1, row.getId());
                ps.setObject(2, row.getTenantId());
                ps.setObject(3, row.getApplicationId());
                ps.setObject(4, row.getServiceId());
                ps.setString(5, row.getMetricName());
                ps.setDouble(6, row.getMetricValue());
                ps.setString(7, row.getUnit());
                ps.setString(8, row.getLabelsJson());
                ps.setTimestamp(9, Timestamp.from(row.getRecordedAt()));
                ps.setTimestamp(10, Timestamp.from(row.getIngestedAt()));
            });
        }
    }

    private void batchInsertLogs(List<ServiceLog> rows) {
        final String sql = """
                INSERT INTO service_logs
                (id, tenant_id, application_id, service_id, level, message, trace_id, span_id, attributes_json, logged_at, ingested_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        for (int start = 0; start < rows.size(); start += JDBC_CHUNK_SIZE) {
            List<ServiceLog> chunk = rows.subList(start, Math.min(rows.size(), start + JDBC_CHUNK_SIZE));
            jdbcTemplate.batchUpdate(sql, chunk, chunk.size(), (ps, row) -> {
                ps.setObject(1, row.getId());
                ps.setObject(2, row.getTenantId());
                ps.setObject(3, row.getApplicationId());
                ps.setObject(4, row.getServiceId());
                ps.setString(5, row.getLevel().name());
                ps.setString(6, row.getMessage());
                ps.setString(7, row.getTraceId());
                ps.setString(8, row.getSpanId());
                ps.setString(9, row.getAttributesJson());
                ps.setTimestamp(10, Timestamp.from(row.getLoggedAt()));
                ps.setTimestamp(11, Timestamp.from(row.getIngestedAt()));
            });
        }
    }

    private MetricSampleView toMetricView(MetricSample sample) {
        return new MetricSampleView(
                sample.getId(),
                sample.getTenantId(),
                sample.getApplicationId(),
                sample.getServiceId(),
                sample.getMetricName(),
                sample.getMetricValue(),
                sample.getUnit(),
                sample.getLabelsJson(),
                sample.getRecordedAt(),
                sample.getIngestedAt()
        );
    }

    private ServiceLogView toLogView(ServiceLog log) {
        return new ServiceLogView(
                log.getId(),
                log.getTenantId(),
                log.getApplicationId(),
                log.getServiceId(),
                log.getLevel(),
                log.getMessage(),
                log.getTraceId(),
                log.getSpanId(),
                log.getAttributesJson(),
                log.getLoggedAt(),
                log.getIngestedAt()
        );
    }

    private String currentCorrelationId() {
        String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
        return corrId != null ? corrId : "";
    }
}
