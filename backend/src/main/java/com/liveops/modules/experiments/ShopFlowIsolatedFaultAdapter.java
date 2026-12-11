package com.liveops.modules.experiments;

import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.service.BadRequestException;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Real HTTP client adapter calling strictly allowlisted ShopFlow-compatible
 * endpoints (/components/{c}/health, /status, /orders, /payments/charge, /faults/inject, /faults/reset).
 */
@Component
public class ShopFlowIsolatedFaultAdapter implements AllowlistedFaultExecutor {

    private static final Set<String> VALID_COMPONENTS = Set.of(
            "order-service", "payment-service", "inventory-service", "database", "background-worker"
    );

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ShopFlowIsolatedFaultAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @Override
    public MetricSnapshotView probeTarget(
            String baseUrl,
            String component,
            int probeCount,
            int maxConcurrentProbes,
            BooleanSupplier cancelled
    ) {
        String normalizedBase = stripTrailingSlash(baseUrl);
        String resolvedComponent = normalizeComponent(component);

        int boundedProbes = Math.max(1, Math.min(25, probeCount));
        String probePath = "payment-service".equals(resolvedComponent) ? "/payments/charge" : "/orders";
        String probePayload = "payment-service".equals(resolvedComponent)
                ? "{}"
                : "{\"sku\":\"SKU-KEYBOARD\",\"quantity\":1,\"customerEmail\":\"regression-probe@liveops.local\"}";

        int failures = 0;
        double totalLatencyMs = 0.0;
        int executedProbes = 0;

        for (int i = 0; i < boundedProbes; i++) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                break;
            }
            long startNanos = System.nanoTime();
            int status = 500;
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(normalizedBase + probePath))
                        .timeout(Duration.ofSeconds(4))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(probePayload))
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                status = resp.statusCode();
            } catch (Exception ex) {
                status = 503;
            }
            double elapsedMs = (System.nanoTime() - startNanos) / 1_000_000.0;
            totalLatencyMs += elapsedMs;
            executedProbes++;
            if (status >= 500 || status == 0) {
                failures++;
            }
        }

        int healthStatus = 503;
        boolean healthy = false;
        try {
            HttpRequest healthReq = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/components/" + resolvedComponent + "/health"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> healthResp = httpClient.send(healthReq, HttpResponse.BodyHandlers.ofString());
            healthStatus = healthResp.statusCode();
            healthy = healthStatus >= 200 && healthStatus < 300;
        } catch (Exception ex) {
            healthStatus = 503;
            healthy = false;
        }

        double dbPoolPct = 0.0;
        int queueDepth = 0;
        List<String> activeFaults = new ArrayList<>();
        Map<String, Double> serviceMetrics = new LinkedHashMap<>();

        try {
            HttpRequest statusReq = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/status"))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            HttpResponse<String> statusResp = httpClient.send(statusReq, HttpResponse.BodyHandlers.ofString());
            if (statusResp.statusCode() >= 200 && statusResp.statusCode() < 300) {
                Map<String, Object> snap = objectMapper.readValue(
                        statusResp.body(),
                        new TypeReference<Map<String, Object>>() {}
                );
                Object faultsObj = snap.get("activeFaults");
                if (faultsObj instanceof List<?> list) {
                    for (Object item : list) {
                        if (item != null) activeFaults.add(item.toString());
                    }
                }
                if (snap.get("database") instanceof Map<?, ?> dbMap) {
                    dbPoolPct = asDouble(dbMap.get("usagePercent"), 0.0);
                    serviceMetrics.put("db_pool_usage_pct", dbPoolPct);
                }
                if (snap.get("worker") instanceof Map<?, ?> workerMap) {
                    queueDepth = (int) Math.round(asDouble(workerMap.get("queueDepth"), 0.0));
                    serviceMetrics.put("queue_depth", (double) queueDepth);
                }
                if (snap.get("components") instanceof Map<?, ?> compsMap) {
                    Object compObj = compsMap.get(resolvedComponent);
                    if (compObj instanceof Map<?, ?> compMetrics) {
                        double compLatency = asDouble(compMetrics.get("latencyMs"), 0.0);
                        double compErr = asDouble(compMetrics.get("errorRatePct"), 0.0);
                        serviceMetrics.put("component_latency_ms", compLatency);
                        serviceMetrics.put("component_error_rate_pct", compErr);
                    }
                }
            }
        } catch (Exception ignored) {
            // Keep measured probe statistics even if /status snapshot is degraded
        }

        double avgProbeLatency = executedProbes > 0 ? Math.round((totalLatencyMs / executedProbes) * 100.0) / 100.0 : 0.0;
        double observedLatency = Math.max(avgProbeLatency, serviceMetrics.getOrDefault("component_latency_ms", 0.0));
        double probeErrorRatePct = executedProbes > 0 ? Math.round(((failures * 100.0) / executedProbes) * 100.0) / 100.0 : 100.0;
        double observedErrorRatePct = Math.max(probeErrorRatePct, serviceMetrics.getOrDefault("component_error_rate_pct", 0.0));

        serviceMetrics.put("probe_avg_latency_ms", avgProbeLatency);
        serviceMetrics.put("probe_error_rate_pct", probeErrorRatePct);

        return new MetricSnapshotView(
                healthy,
                healthStatus,
                observedErrorRatePct,
                observedLatency,
                dbPoolPct,
                queueDepth,
                executedProbes,
                failures,
                activeFaults,
                serviceMetrics,
                Instant.now()
        );
    }

    @Override
    public List<String> injectAllowlistedFault(
            String baseUrl,
            ExperimentFailureType failureType,
            FaultParametersSpec faultParams,
            ResourceLimitsSpec resourceLimits
    ) {
        String normalizedBase = stripTrailingSlash(baseUrl);
        Map<String, Object> payload = new LinkedHashMap<>();

        int maxLatency = resourceLimits != null ? resourceLimits.maxLatencyInjectedMs() : 5000;
        double maxRate = resourceLimits != null ? resourceLimits.maxFaultRate() : 1.0;

        switch (failureType) {
            case SERVICE_LATENCY -> {
                int requested = faultParams != null && faultParams.latencyMs() != null ? faultParams.latencyMs() : 750;
                payload.put("latency_ms", Math.max(50, Math.min(maxLatency, requested)));
            }
            case HTTP_FAILURE -> {
                double requested = faultParams != null && faultParams.http500Rate() != null ? faultParams.http500Rate() : 0.6;
                payload.put("http_500_rate", Math.max(0.05, Math.min(maxRate, requested)));
            }
            case PAYMENT_TIMEOUT -> payload.put("payment_timeout", true);
            case QUEUE_BACKLOG -> payload.put("queue_backlog", true);
            case DB_POOL_STRESS -> payload.put("db_pool_exhaustion", true);
        }

        try {
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/faults/inject"))
                    .timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 403) {
                throw new BadRequestException("Target rejected fault injection outside isolated demo/staging mode");
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Fault injection failed with HTTP " + resp.statusCode());
            }
            Map<String, Object> body = objectMapper.readValue(resp.body(), new TypeReference<Map<String, Object>>() {});
            List<String> active = new ArrayList<>();
            if (body.get("activeFaults") instanceof List<?> list) {
                for (Object item : list) {
                    if (item != null) active.add(item.toString());
                }
            }
            return active;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to invoke allowlisted fault injection endpoint: " + ex.getMessage(), ex);
        }
    }

    @Override
    public boolean resetAllowlistedFaults(String baseUrl, ExperimentFailureType failureType) {
        String normalizedBase = stripTrailingSlash(baseUrl);
        String faultKey = switch (failureType) {
            case SERVICE_LATENCY -> "latency_ms";
            case HTTP_FAILURE -> "http_500_rate";
            case PAYMENT_TIMEOUT -> "payment_timeout";
            case QUEUE_BACKLOG -> "queue_backlog";
            case DB_POOL_STRESS -> "db_pool_exhaustion";
        };

        try {
            String json = objectMapper.writeValueAsString(Map.of("faults", List.of(faultKey)));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/faults/reset"))
                    .timeout(Duration.ofSeconds(4))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() >= 200 && resp.statusCode() < 300;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String normalizeComponent(String component) {
        if (component != null) {
            String lower = component.trim().toLowerCase(Locale.ROOT);
            if (VALID_COMPONENTS.contains(lower)) {
                return lower;
            }
            for (String valid : VALID_COMPONENTS) {
                if (lower.contains(valid.replace("-service", ""))) {
                    return valid;
                }
            }
        }
        return "order-service";
    }

    private static double asDouble(Object val, double fallback) {
        if (val instanceof Number n) return n.doubleValue();
        if (val instanceof String s) {
            try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }
}
