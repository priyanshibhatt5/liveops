package com.liveops.modules.telemetry;

import com.liveops.domain.MonitoredService;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.telemetry.TelemetryDtos.*;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import com.liveops.service.UrlSecurityValidator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class OtelAndPrometheusService {

    private static final Pattern PROM_LINE_PATTERN = Pattern.compile(
            "^([a-zA-Z_:][a-zA-Z0-9_:]*)(?:\\{([^}]*)})?\\s+([-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?|NaN|[+-]?Inf)(?:\\s+(\\d+))?$"
    );
    private static final Pattern PROM_LABEL_PATTERN = Pattern.compile(
            "([a-zA-Z_][a-zA-Z0-9_]*)\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\""
    );

    private final TelemetryService telemetryService;
    private final TelemetryProperties telemetryProperties;
    private final MonitoredServiceRepository serviceRepository;
    private final AuditService auditService;
    private final UrlSecurityValidator urlValidator;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OtelAndPrometheusService(
            TelemetryService telemetryService,
            TelemetryProperties telemetryProperties,
            MonitoredServiceRepository serviceRepository,
            AuditService auditService,
            UrlSecurityValidator urlValidator,
            ObjectMapper objectMapper
    ) {
        this.telemetryService = telemetryService;
        this.telemetryProperties = telemetryProperties;
        this.serviceRepository = serviceRepository;
        this.auditService = auditService;
        this.urlValidator = urlValidator;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public BatchIngestionResult ingestOtlpMetrics(
            ApiKeyPrincipal principal,
            UUID overrideServiceId,
            String rawJson
    ) {
        JsonNode root = parseJson(rawJson);
        JsonNode resourceMetrics = root.get("resourceMetrics");
        if (resourceMetrics == null || !resourceMetrics.isArray() || resourceMetrics.isEmpty()) {
            throw new BadRequestException("OTLP payload must contain non-empty resourceMetrics");
        }

        List<IngestMetricRequest> items = new ArrayList<>();
        int maxBatch = Math.max(1, telemetryProperties.maxBatchSize());

        for (JsonNode rm : resourceMetrics) {
            Map<String, String> resourceAttrs = parseOtlpAttributes(rm.path("resource").path("attributes"));
            MonitoredService service = resolveOtlpService(principal, overrideServiceId, resourceAttrs);
            String defaultServiceLabel = resourceAttrs.getOrDefault("service.name", service.getName());

            for (JsonNode sm : rm.path("scopeMetrics")) {
                for (JsonNode metric : sm.path("metrics")) {
                    String name = metric.path("name").asText("").trim();
                    if (name.isEmpty()) continue;
                    String unit = normalizeOtlpUnit(metric.path("unit").asText("count"));

                    JsonNode points = extractOtlpDataPoints(metric);
                    for (JsonNode dp : points) {
                        if (items.size() >= maxBatch) break;
                        Double value = extractNumericPointValue(metric, dp);
                        if (value == null) continue;
                        Instant recordedAt = parseNanos(dp.path("timeUnixNano").asText(null));
                        Map<String, String> labels = new LinkedHashMap<>();
                        labels.put("otel.service", defaultServiceLabel);
                        labels.putAll(parseOtlpAttributes(dp.path("attributes")));

                        items.add(new IngestMetricRequest(
                                service.getId(),
                                name,
                                value,
                                unit,
                                labels,
                                recordedAt
                        ));
                    }
                }
            }
        }

        if (items.isEmpty()) {
            throw new BadRequestException("No valid OTLP metric data points found in payload");
        }
        return telemetryService.ingestMetricBatch(principal, new BatchMetricRequest(items));
    }

    public BatchIngestionResult ingestOtlpLogs(
            ApiKeyPrincipal principal,
            UUID overrideServiceId,
            String rawJson
    ) {
        JsonNode root = parseJson(rawJson);
        JsonNode resourceLogs = root.get("resourceLogs");
        if (resourceLogs == null || !resourceLogs.isArray() || resourceLogs.isEmpty()) {
            throw new BadRequestException("OTLP payload must contain non-empty resourceLogs");
        }

        List<IngestLogRequest> items = new ArrayList<>();
        int maxBatch = Math.max(1, telemetryProperties.maxBatchSize());

        for (JsonNode rl : resourceLogs) {
            Map<String, String> resourceAttrs = parseOtlpAttributes(rl.path("resource").path("attributes"));
            MonitoredService service = resolveOtlpService(principal, overrideServiceId, resourceAttrs);

            for (JsonNode sl : rl.path("scopeLogs")) {
                for (JsonNode lr : sl.path("logRecords")) {
                    if (items.size() >= maxBatch) break;
                    String severity = mapOtlpSeverity(lr.path("severityText").asText("INFO"));
                    String message = lr.path("body").path("stringValue").asText("");
                    if (message.isBlank()) {
                        message = lr.path("body").asText("");
                    }
                    if (message.isBlank()) continue;

                    String traceId = blankToNull(lr.path("traceId").asText(null));
                    String spanId = blankToNull(lr.path("spanId").asText(null));
                    Instant loggedAt = parseNanos(lr.path("timeUnixNano").asText(null));
                    Map<String, Object> attrs = new LinkedHashMap<>(parseOtlpAttributes(lr.path("attributes")));
                    if (!resourceAttrs.isEmpty() && attrs.size() < 28) {
                        attrs.putIfAbsent("otel_service", resourceAttrs.getOrDefault("service.name", service.getName()));
                    }

                    items.add(new IngestLogRequest(
                            service.getId(),
                            severity,
                            message,
                            traceId,
                            spanId,
                            attrs,
                            loggedAt
                    ));
                }
            }
        }

        if (items.isEmpty()) {
            throw new BadRequestException("No valid OTLP log records found in payload");
        }
        return telemetryService.ingestLogBatch(principal, new BatchLogRequest(items));
    }

    public BatchIngestionResult ingestPrometheusText(
            ApiKeyPrincipal principal,
            UUID serviceId,
            String expositionText
    ) {
        if (expositionText == null || expositionText.isBlank()) {
            throw new BadRequestException("Prometheus metrics payload must not be blank");
        }
        telemetryService.validateServiceOwnership(principal, serviceId, null, null, new HashMap<>());

        List<IngestMetricRequest> appMetrics = new ArrayList<>();
        List<IngestMetricRequest> runtimeMetrics = new ArrayList<>();
        int maxBatch = Math.max(1, telemetryProperties.maxBatchSize());
        Instant now = Instant.now();

        for (String rawLine : expositionText.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Matcher m = PROM_LINE_PATTERN.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String metricName = m.group(1);
            String labelBlock = m.group(2);
            String valueText = m.group(3);
            double value;
            try {
                value = Double.parseDouble(valueText);
            } catch (NumberFormatException ex) {
                continue;
            }
            if (!Double.isFinite(value)) {
                continue;
            }
            Map<String, String> labels = parsePrometheusLabels(labelBlock);
            String unit = inferPrometheusUnit(metricName);
            IngestMetricRequest req = new IngestMetricRequest(
                    serviceId,
                    metricName,
                    value,
                    unit,
                    labels,
                    now
            );

            if (metricName.startsWith("process_") || metricName.startsWith("python_gc_") || metricName.startsWith("jvm_")) {
                if (runtimeMetrics.size() < maxBatch) {
                    runtimeMetrics.add(req);
                }
            } else if (appMetrics.size() < maxBatch) {
                appMetrics.add(req);
            }
        }

        List<IngestMetricRequest> selected = new ArrayList<>(Math.min(maxBatch, appMetrics.size() + runtimeMetrics.size()));
        selected.addAll(appMetrics);
        for (IngestMetricRequest rm : runtimeMetrics) {
            if (selected.size() >= maxBatch) break;
            selected.add(rm);
        }

        if (selected.isEmpty()) {
            throw new BadRequestException("No valid finite Prometheus samples parsed from payload");
        }
        return telemetryService.ingestMetricBatch(principal, new BatchMetricRequest(selected));
    }

    public BatchIngestionResult scrapeServicePrometheus(LiveOpsPrincipal actor, UUID serviceId) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Service not found"));
        if (service.getPrometheusScrapeUrl() == null || service.getPrometheusScrapeUrl().isBlank()) {
            throw new BadRequestException("Service does not have a prometheusScrapeUrl configured");
        }
        if (service.getApplicationId() == null) {
            throw new BadRequestException("Link service to an Application before ingesting scraped Prometheus metrics");
        }

        urlValidator.validateOutboundUrl(service.getPrometheusScrapeUrl());

        String body;
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(service.getPrometheusScrapeUrl()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "text/plain; version=0.0.4")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BadRequestException("Prometheus scrape returned HTTP " + resp.statusCode());
            }
            body = resp.body();
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BadRequestException("Failed to scrape Prometheus endpoint: " + ex.getMessage());
        }

        ApiKeyPrincipal syntheticPrincipal = new ApiKeyPrincipal(
                actor.userId(),
                actor.tenantId(),
                service.getApplicationId(),
                "prom-scrape"
        );
        BatchIngestionResult result = ingestPrometheusText(syntheticPrincipal, service.getId(), body);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "PROMETHEUS_SCRAPED",
                "MONITORED_SERVICE",
                service.getId().toString(),
                "Scraped " + result.acceptedCount() + " Prometheus metrics from " + service.getPrometheusScrapeUrl()
        );
        return result;
    }

    private MonitoredService resolveOtlpService(
            ApiKeyPrincipal principal,
            UUID overrideServiceId,
            Map<String, String> resourceAttrs
    ) {
        UUID candidateId = overrideServiceId;
        if (candidateId == null && resourceAttrs.containsKey("liveops.service_id")) {
            try {
                candidateId = UUID.fromString(resourceAttrs.get("liveops.service_id"));
            } catch (IllegalArgumentException ex) {
                throw new BadRequestException("Invalid UUID in resource attribute liveops.service_id");
            }
        }
        if (candidateId != null) {
            return telemetryService.validateServiceOwnership(principal, candidateId, null, null, new HashMap<>());
        }

        String serviceKey = resourceAttrs.get("liveops.service_key");
        if (serviceKey != null && !serviceKey.isBlank()) {
            MonitoredService svc = serviceRepository.findByServiceKey(serviceKey.trim())
                    .orElseThrow(() -> new NotFoundException("Unknown liveops.service_key: " + serviceKey));
            return telemetryService.validateServiceOwnership(principal, svc.getId(), null, null, new HashMap<>());
        }

        String serviceName = resourceAttrs.get("service.name");
        if (serviceName != null && !serviceName.isBlank()) {
            MonitoredService svc = serviceRepository.findByTenantIdAndApplicationIdAndNameIgnoreCase(
                            principal.tenantId(), principal.applicationId(), serviceName.trim())
                    .orElseThrow(() -> new NotFoundException("No monitored service named '" + serviceName + "' in application"));
            return svc;
        }

        throw new BadRequestException("OTLP resource requires liveops.service_id, liveops.service_key, or service.name");
    }

    private JsonNode parseJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new BadRequestException("OTLP JSON payload must not be blank");
        }
        try {
            return objectMapper.readTree(rawJson);
        } catch (Exception ex) {
            throw new BadRequestException("Malformed OTLP JSON payload");
        }
    }

    private Map<String, String> parseOtlpAttributes(JsonNode attrsNode) {
        Map<String, String> attrs = new LinkedHashMap<>();
        if (attrsNode == null || !attrsNode.isArray()) {
            return attrs;
        }
        for (JsonNode entry : attrsNode) {
            String key = entry.path("key").asText("").trim();
            if (key.isEmpty() || attrs.size() >= 18) continue;
            JsonNode valNode = entry.path("value");
            String val = valNode.has("stringValue") ? valNode.get("stringValue").asText("")
                    : valNode.has("intValue") ? valNode.get("intValue").asText("")
                    : valNode.has("doubleValue") ? valNode.get("doubleValue").asText("")
                    : valNode.has("boolValue") ? valNode.get("boolValue").asText("")
                    : "";
            if (!val.isEmpty()) {
                attrs.put(key, val.length() > 240 ? val.substring(0, 240) : val);
            }
        }
        return attrs;
    }

    private JsonNode extractOtlpDataPoints(JsonNode metric) {
        if (metric.has("gauge")) return metric.path("gauge").path("dataPoints");
        if (metric.has("sum")) return metric.path("sum").path("dataPoints");
        if (metric.has("histogram")) return metric.path("histogram").path("dataPoints");
        return objectMapper.createArrayNode();
    }

    private Double extractNumericPointValue(JsonNode metric, JsonNode dp) {
        if (dp.has("asDouble")) return dp.get("asDouble").asDouble();
        if (dp.has("asInt")) return dp.get("asInt").asDouble();
        if (metric.has("histogram") && dp.has("sum")) {
            double sum = dp.get("sum").asDouble();
            long count = dp.path("count").asLong(1L);
            return count > 0 ? sum / count : sum;
        }
        return null;
    }

    private Instant parseNanos(String nanosText) {
        if (nanosText == null || nanosText.isBlank()) {
            return Instant.now();
        }
        try {
            long nanos = Long.parseLong(nanosText.trim());
            return Instant.ofEpochSecond(nanos / 1_000_000_000L, nanos % 1_000_000_000L);
        } catch (NumberFormatException ex) {
            return Instant.now();
        }
    }

    private String normalizeOtlpUnit(String unit) {
        if (unit == null || unit.isBlank()) return "count";
        return switch (unit.trim()) {
            case "ms" -> "ms";
            case "s", "sec", "seconds" -> "seconds";
            case "%", "percent" -> "percent";
            case "By", "bytes" -> "bytes";
            case "1", "{requests}", "count" -> "count";
            case "{requests}/s", "rps" -> "rps";
            default -> "count";
        };
    }

    private String mapOtlpSeverity(String severityText) {
        if (severityText == null || severityText.isBlank()) return "INFO";
        String upper = severityText.trim().toUpperCase(Locale.ROOT);
        if (upper.startsWith("WARN")) return "WARN";
        if (upper.startsWith("ERR")) return "ERROR";
        if (upper.startsWith("FATAL") || upper.startsWith("CRIT")) return "FATAL";
        if (upper.startsWith("DEB")) return "DEBUG";
        if (upper.startsWith("TRA")) return "TRACE";
        return "INFO";
    }

    private Map<String, String> parsePrometheusLabels(String labelBlock) {
        Map<String, String> labels = new LinkedHashMap<>();
        if (labelBlock == null || labelBlock.isBlank()) {
            return labels;
        }
        Matcher lm = PROM_LABEL_PATTERN.matcher(labelBlock);
        while (lm.find() && labels.size() < 18) {
            String key = lm.group(1);
            String val = lm.group(2).replace("\\\"", "\"").replace("\\\\", "\\");
            labels.put(key, val.length() > 240 ? val.substring(0, 240) : val);
        }
        return labels;
    }

    private String inferPrometheusUnit(String metricName) {
        String lower = metricName.toLowerCase(Locale.ROOT);
        if (lower.endsWith("_ms") || lower.contains("latency_ms")) return "ms";
        if (lower.endsWith("_seconds")) return "seconds";
        if (lower.endsWith("_percent") || lower.endsWith("_pct")) return "percent";
        if (lower.endsWith("_bytes")) return "bytes";
        if (lower.endsWith("_ratio")) return "ratio";
        if (lower.endsWith("_rps")) return "rps";
        return "count";
    }

    private String blankToNull(String val) {
        return val != null && !val.isBlank() ? val.trim() : null;
    }
}
