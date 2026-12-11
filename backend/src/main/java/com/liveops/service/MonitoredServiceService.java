package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.*;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.applications.ApplicationRepository;
import com.liveops.modules.audit.AuditService;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.ServiceDtos.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

@Service
public class MonitoredServiceService {

    private final MonitoredServiceRepository serviceRepository;
    private final HealthCheckLogRepository logRepository;
    private final ApplicationRepository applicationRepository;
    private final AlertRecordRepository alertRepository;
    private final IncidentService incidentService;
    private final AuditService auditService;
    private final RealtimeBroadcaster broadcaster;
    private final UrlSecurityValidator urlValidator;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Timer probeLatencyTimer;

    public MonitoredServiceService(
            MonitoredServiceRepository serviceRepository,
            HealthCheckLogRepository logRepository,
            ApplicationRepository applicationRepository,
            AlertRecordRepository alertRepository,
            IncidentService incidentService,
            AuditService auditService,
            RealtimeBroadcaster broadcaster,
            UrlSecurityValidator urlValidator,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this.serviceRepository = serviceRepository;
        this.logRepository = logRepository;
        this.applicationRepository = applicationRepository;
        this.alertRepository = alertRepository;
        this.incidentService = incidentService;
        this.auditService = auditService;
        this.broadcaster = broadcaster;
        this.urlValidator = urlValidator;
        this.objectMapper = objectMapper;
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
        if (request.tier() != null && !request.tier().isBlank()) {
            service.setTier(request.tier().trim().toUpperCase());
        }
        if (request.runtime() != null && !request.runtime().isBlank()) {
            service.setRuntime(request.runtime().trim());
        }
        if (request.versionTag() != null && !request.versionTag().isBlank()) {
            service.setVersionTag(request.versionTag().trim());
        }
        if (request.prometheusScrapeUrl() != null && !request.prometheusScrapeUrl().isBlank()) {
            urlValidator.validateOutboundUrl(request.prometheusScrapeUrl().trim());
            service.setPrometheusScrapeUrl(request.prometheusScrapeUrl().trim());
        }
        service.setMetadataJson(serializeMetadata(request.metadata()));
        serviceRepository.save(service);
        ServiceView view = toView(service);
        broadcastServiceUpdate(view);
        return view;
    }

    @Transactional(readOnly = true)
    public List<ServiceView> listServices(UUID tenantId, UUID applicationId) {
        List<MonitoredService> services = applicationId != null
                ? serviceRepository.findByTenantIdAndApplicationIdOrderByCreatedAtDesc(tenantId, applicationId)
                : serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        return services.stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<ServiceView> listServices(UUID tenantId) {
        return listServices(tenantId, null);
    }

    @Transactional(readOnly = true)
    public ServiceView getService(UUID tenantId, UUID serviceId) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));
        return toView(service);
    }

    @Transactional
    public ServiceView updateService(LiveOpsPrincipal actor, UUID serviceId, UpdateServiceRequest request) {
        MonitoredService service = serviceRepository.findByIdAndTenantId(serviceId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Service not found"));

        if (request.name() != null && !request.name().isBlank()) {
            service.setName(request.name().trim());
        }
        if (request.healthUrl() != null && !request.healthUrl().isBlank()) {
            urlValidator.validateOutboundUrl(request.healthUrl().trim());
            service.setHealthUrl(request.healthUrl().trim());
        }
        if (request.checkIntervalSeconds() != null) {
            service.setCheckIntervalSeconds(request.checkIntervalSeconds());
        }
        if (request.failureThreshold() != null) {
            service.setFailureThreshold(request.failureThreshold());
        }
        if (request.applicationId() != null) {
            applicationRepository.findByIdAndTenantId(request.applicationId(), actor.tenantId())
                    .orElseThrow(() -> new NotFoundException("Application not found in organization"));
            service.setApplicationId(request.applicationId());
        }
        if (request.githubRepo() != null) {
            service.setGithubRepo(request.githubRepo().isBlank() ? null : request.githubRepo().trim());
        }
        if (request.githubWebhookSecret() != null) {
            service.setGithubWebhookSecret(request.githubWebhookSecret().isBlank() ? null : request.githubWebhookSecret().trim());
        }
        if (request.tier() != null && !request.tier().isBlank()) {
            service.setTier(request.tier().trim().toUpperCase());
        }
        if (request.runtime() != null) {
            service.setRuntime(request.runtime().isBlank() ? null : request.runtime().trim());
        }
        if (request.versionTag() != null) {
            service.setVersionTag(request.versionTag().isBlank() ? null : request.versionTag().trim());
        }
        if (request.prometheusScrapeUrl() != null) {
            String scrapeUrl = request.prometheusScrapeUrl().trim();
            if (scrapeUrl.isEmpty()) {
                service.setPrometheusScrapeUrl(null);
            } else {
                urlValidator.validateOutboundUrl(scrapeUrl);
                service.setPrometheusScrapeUrl(scrapeUrl);
            }
        }
        if (request.metadata() != null) {
            service.setMetadataJson(serializeMetadata(request.metadata()));
        }

        serviceRepository.save(service);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "SERVICE_CONFIG_UPDATED",
                "MONITORED_SERVICE",
                service.getId().toString(),
                "Updated monitoring configuration and metadata for " + service.getName()
        );
        ServiceView view = toView(service);
        broadcastServiceUpdate(view);
        return view;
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
                String fp = "health-check:" + service.getId();
                String groupKey = "svc:" + service.getId();
                IncidentView incident = incidentService.ingestAlert(
                        service.getTenantId(),
                        service.getId(),
                        service.getName() + " health check failing",
                        "Health endpoint " + service.getHealthUrl() + " failed (" + message + ")",
                        IncidentSeverity.CRITICAL,
                        IncidentSource.HEALTH_CHECK,
                        fp,
                        groupKey
                );
                AlertRecord alert = new AlertRecord(
                        UUID.randomUUID(),
                        service.getTenantId(),
                        service.getApplicationId(),
                        service.getId(),
                        incident.id(),
                        "hc:" + UUID.randomUUID(),
                        fp,
                        "HEALTH_CHECK",
                        AlertRecordStatus.FIRING,
                        IncidentSeverity.CRITICAL,
                        service.getName() + "_health_check",
                        service.getName() + " health check failing",
                        message,
                        "{}",
                        "{}",
                        null,
                        now,
                        null,
                        now
                );
                alert.setGroupKey(groupKey);
                alertRepository.save(alert);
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
                service.getTier(),
                service.getRuntime(),
                service.getVersionTag(),
                service.getPrometheusScrapeUrl(),
                service.getMetadataJson(),
                service.getCreatedAt()
        );
    }

    private String serializeMetadata(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return "{}";
        }
        if (metadata.size() > 25) {
            throw new BadRequestException("Service metadata exceeds 25 entries");
        }
        try {
            return objectMapper.writeValueAsString(new TreeMap<>(metadata));
        } catch (Exception ex) {
            throw new BadRequestException("Failed to serialize service metadata");
        }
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
