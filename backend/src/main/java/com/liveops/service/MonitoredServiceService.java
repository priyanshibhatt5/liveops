package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.*;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.web.dto.ServiceDtos.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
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
    private final IncidentService incidentService;
    private final SimpMessagingTemplate messagingTemplate;
    private final AppProperties properties;
    private final HttpClient httpClient;
    private final Timer probeLatencyTimer;

    public MonitoredServiceService(
            MonitoredServiceRepository serviceRepository,
            HealthCheckLogRepository logRepository,
            IncidentService incidentService,
            SimpMessagingTemplate messagingTemplate,
            AppProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.serviceRepository = serviceRepository;
        this.logRepository = logRepository;
        this.incidentService = incidentService;
        this.messagingTemplate = messagingTemplate;
        this.properties = properties;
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
        validateHealthUrl(request.healthUrl().trim());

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

    private void validateHealthUrl(String rawUrl) {
        URI uri;
        try {
            uri = URI.create(rawUrl);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Invalid health check URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw new BadRequestException("Health check URL must use http or https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new BadRequestException("Health check URL must contain a valid host");
        }
        if (!properties.allowPrivateHealthUrls()) {
            try {
                InetAddress addr = InetAddress.getByName(uri.getHost());
                if (addr.isAnyLocalAddress()
                        || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress()
                        || addr.isSiteLocalAddress()) {
                    throw new BadRequestException("Private or loopback health check URLs are disabled");
                }
            } catch (BadRequestException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new BadRequestException("Unable to resolve health check host");
            }
        }
    }

    private void broadcastServiceUpdate(ServiceView view) {
        messagingTemplate.convertAndSend("/topic/tenants/" + view.tenantId() + "/services", view);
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
