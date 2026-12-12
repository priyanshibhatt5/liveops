package com.liveops.modules.remediation;

import com.liveops.modules.experiments.RegressionDtos.MetricSnapshotView;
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
 * HTTP/1.1 adapter invoking allowlisted /remediation/execute and health/status verification
 * endpoints against isolated ShopFlow or compatible services.
 */
@Component
public class HttpRemediationActionAdapter implements AllowlistedRemediationExecutor {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpRemediationActionAdapter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    @Override
    public MetricSnapshotView probeHealth(String baseUrl, String component, BooleanSupplier cancelled) {
        String normalizedBase = stripTrailingSlash(baseUrl);
        String resolvedComponent = normalizeComponent(component);

        int healthStatus = 503;
        boolean healthy = false;
        long latencyStart = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/components/" + resolvedComponent + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            healthStatus = resp.statusCode();
            healthy = healthStatus >= 200 && healthStatus < 300;
        } catch (Exception ex) {
            healthStatus = 503;
            healthy = false;
        }
        double probeLatency = Math.round(((System.nanoTime() - latencyStart) / 1_000_000.0) * 100.0) / 100.0;

        double dbPoolPct = 0.0;
        int queueDepth = 0;
        double compLatency = probeLatency;
        double compErrRate = healthy ? 0.0 : 100.0;
        List<String> activeFaults = new ArrayList<>();
        Map<String, Double> metrics = new LinkedHashMap<>();

        if (cancelled == null || !cancelled.getAsBoolean()) {
            try {
                HttpRequest statusReq = HttpRequest.newBuilder()
                        .uri(URI.create(normalizedBase + "/status"))
                        .timeout(Duration.ofSeconds(3))
                        .GET()
                        .build();
                HttpResponse<String> statusResp = httpClient.send(statusReq, HttpResponse.BodyHandlers.ofString());
                if (statusResp.statusCode() >= 200 && statusResp.statusCode() < 300) {
                    Map<String, Object> snap = objectMapper.readValue(
                            statusResp.body(),
                            new TypeReference<Map<String, Object>>() {}
                    );
                    if (snap.get("activeFaults") instanceof List<?> list) {
                        for (Object o : list) {
                            if (o != null) activeFaults.add(o.toString());
                        }
                    }
                    if (snap.get("database") instanceof Map<?, ?> dbMap) {
                        dbPoolPct = asDouble(dbMap.get("usagePercent"), 0.0);
                        metrics.put("db_pool_usage_pct", dbPoolPct);
                    }
                    if (snap.get("worker") instanceof Map<?, ?> workerMap) {
                        queueDepth = (int) Math.round(asDouble(workerMap.get("queueDepth"), 0.0));
                        metrics.put("queue_depth", (double) queueDepth);
                    }
                    if (snap.get("components") instanceof Map<?, ?> comps
                            && comps.get(resolvedComponent) instanceof Map<?, ?> compMetrics) {
                        compLatency = Math.max(probeLatency, asDouble(compMetrics.get("latencyMs"), probeLatency));
                        compErrRate = asDouble(compMetrics.get("errorRatePct"), compErrRate);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        metrics.put("component_latency_ms", compLatency);
        metrics.put("component_error_rate_pct", compErrRate);

        return new MetricSnapshotView(
                healthy,
                healthStatus,
                compErrRate,
                compLatency,
                dbPoolPct,
                queueDepth,
                1,
                healthy ? 0 : 1,
                activeFaults,
                metrics,
                Instant.now()
        );
    }

    @Override
    public RemediationCommandResult executeAllowlistedAction(
            String baseUrl,
            String actionName,
            String component,
            Map<String, Object> parameters,
            int requestTimeoutSeconds
    ) {
        String normalizedBase = stripTrailingSlash(baseUrl);
        String resolvedComponent = normalizeComponent(component);
        int boundedTimeout = Math.max(2, Math.min(30, requestTimeoutSeconds));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", actionName);
        payload.put("component", resolvedComponent);
        payload.put("parameters", parameters != null ? parameters : Map.of());

        try {
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBase + "/remediation/execute"))
                    .timeout(Duration.ofSeconds(boundedTimeout))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                Map<String, Object> body = objectMapper.readValue(
                        resp.body(),
                        new TypeReference<Map<String, Object>>() {}
                );
                boolean cmdOk = Boolean.TRUE.equals(body.get("commandSucceeded"));
                String msg = body.get("message") != null ? body.get("message").toString() : "Command completed";
                @SuppressWarnings("unchecked")
                Map<String, Object> rollbackState = body.get("rollbackState") instanceof Map<?, ?> rm
                        ? (Map<String, Object>) rm
                        : Map.of();
                return new RemediationCommandResult(cmdOk, resp.statusCode(), msg, rollbackState);
            }
            return new RemediationCommandResult(
                    false,
                    resp.statusCode(),
                    "Remediation endpoint returned HTTP " + resp.statusCode(),
                    Map.of()
            );
        } catch (Exception ex) {
            return new RemediationCommandResult(
                    false,
                    0,
                    "Remediation transport/timeout error: " + ex.getMessage(),
                    Map.of()
            );
        }
    }

    private static String stripTrailingSlash(String u) {
        return u != null && u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    private static String normalizeComponent(String comp) {
        if (comp == null || comp.isBlank()) return "order-service";
        String lower = comp.trim().toLowerCase(Locale.ROOT);
        for (String c : RemediationActionType.allowedComponents()) {
            if (lower.equals(c) || lower.contains(c.replace("-service", ""))) {
                return c;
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
