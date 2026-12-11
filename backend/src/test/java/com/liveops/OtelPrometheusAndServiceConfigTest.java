package com.liveops;

import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreatedApiKeyView;
import com.liveops.modules.audit.AuditLogRepository;
import com.liveops.modules.telemetry.TelemetryDtos.*;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import com.liveops.web.dto.ServiceDtos.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "liveops.allow-private-health-urls=true",
        "spring.datasource.url=jdbc:h2:mem:liveops_subprompt3_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class OtelPrometheusAndServiceConfigTest {

    @LocalServerPort
    private int port;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void serviceMetadataConfigOtlpAndPrometheusCollectionWorkWithTenantIsolation() throws Exception {
        RestClient http = client();

        // Start lightweight mock Prometheus exporter endpoint
        HttpServer promExporter = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String promBody = """
                # HELP shopflow_db_pool_usage_percent DB pool percentage
                # TYPE shopflow_db_pool_usage_percent gauge
                shopflow_db_pool_usage_percent{component="database"} 68.5
                # TYPE shopflow_http_request_latency_ms gauge
                shopflow_http_request_latency_ms{component="payment-service"} 54.2
                """;
        promExporter.createContext("/metrics", exchange -> {
            byte[] bytes = promBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; version=0.0.4");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        promExporter.start();
        String promUrl = "http://127.0.0.1:" + promExporter.getAddress().getPort() + "/metrics";

        try {
            AuthResponse orgA = http.post().uri("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new RegisterRequest("Sub3 Org A", "Alice", "sub3a@org.io", "Password123!"))
                    .retrieve()
                    .body(AuthResponse.class);
            AuthResponse orgB = http.post().uri("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new RegisterRequest("Sub3 Org B", "Bob", "sub3b@org.io", "Password123!"))
                    .retrieve()
                    .body(AuthResponse.class);
            assertNotNull(orgA);
            assertNotNull(orgB);

            ApplicationView appA = http.post().uri("/api/v1/applications")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateApplicationRequest("ShopFlow", "staging", "https://github.com/org/shopflow", null))
                    .retrieve()
                    .body(ApplicationView.class);
            ApplicationView appB = http.post().uri("/api/v1/applications")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateApplicationRequest("BetaApp", "staging", null, null))
                    .retrieve()
                    .body(ApplicationView.class);
            assertNotNull(appA);
            assertNotNull(appB);

            CreatedApiKeyView keyA = http.post().uri("/api/v1/applications/" + appA.id() + "/api-keys")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateApiKeyRequest("ShopFlow Key"))
                    .retrieve()
                    .body(CreatedApiKeyView.class);
            CreatedApiKeyView keyB = http.post().uri("/api/v1/applications/" + appB.id() + "/api-keys")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateApiKeyRequest("Beta Key"))
                    .retrieve()
                    .body(CreatedApiKeyView.class);
            assertNotNull(keyA);
            assertNotNull(keyB);

            // 1. Register service with metadata & monitoring config
            ServiceView svc = http.post().uri("/api/services")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreateServiceRequest(
                            "payment-service",
                            "http://127.0.0.1:8095/components/payment-service/health",
                            30, 2, "org/shopflow", null, appA.id(),
                            "CRITICAL_PATH", "python-fastapi", "v1-stable", promUrl, Map.of("region", "us-east")
                    ))
                    .retrieve()
                    .body(ServiceView.class);
            assertNotNull(svc);
            assertEquals("CRITICAL_PATH", svc.tier());
            assertEquals("python-fastapi", svc.runtime());
            assertEquals(promUrl, svc.prometheusScrapeUrl());

            // Filter services by applicationId & update monitoring configuration
            List<ServiceView> appServices = http.get().uri("/api/services?applicationId=" + appA.id())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            assertNotNull(appServices);
            assertEquals(1, appServices.size());

            ServiceView updatedSvc = http.patch().uri("/api/v1/services/" + svc.id())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new UpdateServiceRequest(
                            null, null, 15, 3, null, null, null,
                            null, null, "v1.1-patched", null, Map.of("region", "eu-west", "team", "payments")
                    ))
                    .retrieve()
                    .body(ServiceView.class);
            assertNotNull(updatedSvc);
            assertEquals(15, updatedSvc.checkIntervalSeconds());
            assertEquals("v1.1-patched", updatedSvc.versionTag());
            assertFalse(auditLogRepository.findByTenantIdAndActionOrderByCreatedAtDesc(
                    orgA.user().tenantId(), "SERVICE_CONFIG_UPDATED", PageRequest.of(0, 10)).isEmpty());

            // Cross-tenant service update blocked (404)
            HttpClientErrorException crossSvcPatch = assertThrows(HttpClientErrorException.class, () ->
                    http.patch().uri("/api/v1/services/" + svc.id())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new UpdateServiceRequest(null, null, 10, null, null, null, null, null, null, null, null, null))
                            .retrieve()
                            .toBodilessEntity()
            );
            assertEquals(HttpStatus.NOT_FOUND, crossSvcPatch.getStatusCode());

            // 2. OTLP-JSON metrics ingestion
            String nowNanos = String.valueOf(Instant.now().toEpochMilli() * 1_000_000L);
            String otlpMetricsJson = """
                    {
                      "resourceMetrics": [{
                        "resource": {
                          "attributes": [
                            {"key": "service.name", "value": {"stringValue": "payment-service"}},
                            {"key": "liveops.service_id", "value": {"stringValue": "%s"}}
                          ]
                        },
                        "scopeMetrics": [{
                          "metrics": [{
                            "name": "otel.payment.charge.duration",
                            "unit": "ms",
                            "gauge": {
                              "dataPoints": [{
                                "asDouble": 63.4,
                                "timeUnixNano": "%s",
                                "attributes": [{"key": "http.method", "value": {"stringValue": "POST"}}]
                              }]
                            }
                          }]
                        }]
                      }]
                    }
                    """.formatted(svc.id(), nowNanos);

            BatchIngestionResult otlpMetricRes = http.post().uri("/api/v1/telemetry/otel/metrics")
                    .header("X-LiveOps-Key", keyA.rawKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(otlpMetricsJson)
                    .retrieve()
                    .body(BatchIngestionResult.class);
            assertNotNull(otlpMetricRes);
            assertEquals(1, otlpMetricRes.acceptedCount());

            // OTLP-JSON logs ingestion
            String otlpLogsJson = """
                    {
                      "resourceLogs": [{
                        "resource": {
                          "attributes": [{"key": "service.name", "value": {"stringValue": "payment-service"}}]
                        },
                        "scopeLogs": [{
                          "logRecords": [{
                            "severityText": "ERROR",
                            "body": {"stringValue": "OTLP gateway charge span timed out"},
                            "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
                            "spanId": "00f067aa0ba902b7",
                            "timeUnixNano": "%s"
                          }]
                        }]
                      }]
                    }
                    """.formatted(nowNanos);

            BatchIngestionResult otlpLogRes = http.post().uri("/api/v1/telemetry/otel/logs")
                    .header("X-LiveOps-Key", keyA.rawKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(otlpLogsJson)
                    .retrieve()
                    .body(BatchIngestionResult.class);
            assertNotNull(otlpLogRes);
            assertEquals(1, otlpLogRes.acceptedCount());

            // Cross-tenant OTLP blocked (403)
            HttpClientErrorException crossOtlp = assertThrows(HttpClientErrorException.class, () ->
                    http.post().uri("/api/v1/telemetry/otel/metrics")
                            .header("X-LiveOps-Key", keyB.rawKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(otlpMetricsJson)
                            .retrieve()
                            .toBodilessEntity()
            );
            assertEquals(HttpStatus.FORBIDDEN, crossOtlp.getStatusCode());

            // 3. Active Prometheus scrape against /metrics endpoint
            BatchIngestionResult scrapeRes = http.post().uri("/api/services/" + svc.id() + "/scrape-prometheus")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .retrieve()
                    .body(BatchIngestionResult.class);
            assertNotNull(scrapeRes);
            assertEquals(2, scrapeRes.acceptedCount());

            // 4. Metric names discovery + historical time-range query
            List<String> metricNames = http.get().uri("/api/v1/telemetry/metrics/names?serviceId=" + svc.id())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            assertNotNull(metricNames);
            assertTrue(metricNames.contains("otel.payment.charge.duration"));
            assertTrue(metricNames.contains("shopflow_db_pool_usage_percent"));
            assertTrue(metricNames.contains("shopflow_http_request_latency_ms"));

            List<MetricSampleView> historicalSeries = http.get()
                    .uri("/api/v1/telemetry/metrics?serviceId=" + svc.id() + "&metricName=shopflow_db_pool_usage_percent")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            assertNotNull(historicalSeries);
            assertEquals(1, historicalSeries.size());
            assertEquals(68.5, historicalSeries.getFirst().value(), 0.01);
        } finally {
            promExporter.stop(0);
        }
    }
}
