package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.*;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.web.dto.ServiceDtos.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class MonitoredServiceService {

    private final MonitoredServiceRepository serviceRepository;
    private final HealthCheckLogRepository logRepository;
    private final ApplicationRepository applicationRepository;
    private final IncidentService incidentService;
    private final RealtimeBroadcaster broadcaster;
    private final UrlSecurityValidator urlValidator;
    private final HttpClient httpClient;
    private final Timer probeLatencyTimer;

    public MonitoredServiceService(
            MonitoredServiceRepository serviceRepository,
            HealthCheckLogRepository logRepository,
            ApplicationRepository applicationRepository,
            IncidentService incidentService,
            RealtimeBroadcaster broadcaster,
            UrlSecurityValidator urlValidator,
            MeterRegistry meterRegistry
    ) {
        this.serviceRepository = serviceRepository;
        this.logRepository = logRepository;
        this.applicationRepository = applicationRepository;
        this.incidentService = incidentService;
        this.broadcaster = broadcaster;
        this.urlValidator = urlValidator;
        this.probeLatencyTimer = Timer.builder("liveops.healthcheck.latency")
                .description("Latency of HTTP health probes")
                .register(meterRegistry);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Transactional
    public ServiceView createService(UUID tenantId, CreateServiceRequest request) {
        urlValidator.validateOutboundUrl(request.healthUrl().trim());

        String serviceKey = "svc_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        int interval = request.checkIntervalSeconds() != null ? request.checkIntervalSeconds() : 30;
        int threshold = request.failureThreshold() != null ? request.failureThreshold() : 2;

        MonitoredService service = new MonitoredService(
                UUID.randomUUID(),
                tenantId,
                request.name().trim(),
                serviceKey,
                request.healthUrl().trim(),
                interval,
                threshold,
                Instant.now()
        );
        if (request.githubRepo() != null && !request.githubRepo().isBlank()) {
            service.setGithubRepo(request.githubRepo().trim());
        }
        if (request.githubWebhookSecret() != null && !request.githubWebhookSecret().isBlank()) {
            service.setGithubWebhookSecret(request.githubWebhookSecret().trim());
        }
        if (request.applicationId() != null) {
            applicationRepository.findByIdAndTenantId(request.applicationId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Application not found in organization"));
            service.setApplicationId(request.applicationId());
        }
        serviceRepository.save(service);
        ServiceView view = toView(service);
        broadcastServiceUpdate(view);
        return view;
    }

    @Transactional(readOnly = true)
    public List<ServiceView> listServices(UUID tenantId) {
        return serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<HealthCheckLogView> listLogs(UUID tenantId, UUID serviceId) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));
        return logRepository.findTop30ByServiceIdAndTenantIdOrderByCheckedAtDesc(serviceId, tenantId)
                .stream()
                .map(this::toLogView)
                .toList();
    }

    @Transactional
    public ServiceView toggleEnabled(UUID tenantId, UUID serviceId, boolean enabled) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));
        service.setEnabled(enabled);
        serviceRepository.save(service);
        ServiceView view = toView(service);
        broadcastServiceUpdate(view);
        return view;
    }

    @Transactional
    public ServiceView probeNow(UUID tenantId, UUID serviceId) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));
        return executeProbe(service.getId());
    }

    @Transactional
    public ServiceView executeProbe(UUID serviceId) {
        MonitoredService service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new NotFoundException("Service not found"));

        long startNanos = System.nanoTime();
        boolean healthy = false;
        Integer statusCode = null;
        String message;

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(service.getHealthUrl()))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
            statusCode = resp.statusCode();
            healthy = statusCode >= 200 && statusCode < 400;
            message = healthy ? "HTTP " + statusCode : "Unexpected HTTP " + statusCode;
        } catch (Exception ex) {
            message = ex.getClass().getSimpleName() + ": " + (ex.getMessage() != null ? ex.getMessage() : "Probe failed");
        }

        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        probeLatencyTimer.record(Duration.ofMillis(latencyMs));
        Instant now = Instant.now();

        logRepository.save(new HealthCheckLog(
                UUID.randomUUID(),
                service.getTenantId(),
                service.getId(),
                healthy,
                statusCode,
                latencyMs,
                message,
                now
        ));

        ServiceHealthStatus previousStatus = service.getCurrentStatus();
        if (healthy) {
            service.recordHealthy(now);
            serviceRepository.save(service);
            if (previousStatus == ServiceHealthStatus.DOWN || previousStatus == ServiceHealthStatus.DEGRADED) {
                incidentService.resolveHealthRecovery(service.getTenantId(), service.getId(), service.getName());
            }
        } else {
            service.recordFailure(now, message);
            serviceRepository.save(service);
            if (service.getCurrentStatus() == ServiceHealthStatus.DOWN) {
                incidentService.ingestAlert(
                        service.getTenantId(),
                        service.getId(),
                        service.getName() + " health check failing",
                        "Health endpoint " + service.getHealthUrl() + " failed (" + message + ")",
                        IncidentSeverity.CRITICAL,
                        IncidentSource.HEALTH_CHECK,
                        "health-check:" + service.getId()
                );
            }
        }

        ServiceView view = toView(service);
        broadcastServiceUpdate(view);
        return view;
    }

    private void broadcastServiceUpdate(ServiceView view) {
        broadcaster.broadcast("/topic/tenants/" + view.tenantId() + "/services", view);
    }

    private ServiceView toView(MonitoredService service) {
        return new ServiceView(
                service.getId(),
                service.getTenantId(),
                service.getName(),
                service.getServiceKey(),
                service.getHealthUrl(),
                service.getCheckIntervalSeconds(),
                service.getFailureThreshold(),
                service.getConsecutiveFailures(),
                service.getCurrentStatus(),
                service.getLastCheckedAt(),
                service.getLastError(),
                service.isEnabled(),
                service.getGithubRepo(),
                service.getApplicationId(),
                service.getCreatedAt()
        );
    }

    private HealthCheckLogView toLogView(HealthCheckLog log) {
        return new HealthCheckLogView(
                log.getId(),
                log.getServiceId(),
                log.isHealthy(),
                log.getStatusCode(),
                log.getLatencyMs(),
                log.getMessage(),
                log.getCheckedAt()
        );
    }
}
