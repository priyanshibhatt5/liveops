package com.liveops.service;

import com.liveops.domain.MonitoredService;
import com.liveops.domain.NotificationLog;
import com.liveops.domain.Runbook;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.repository.NotificationLogRepository;
import com.liveops.repository.RunbookRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.OperationsDtos.CreateRunbookRequest;
import com.liveops.web.dto.OperationsDtos.NotificationLogView;
import com.liveops.web.dto.OperationsDtos.RunbookView;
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
public class RunbookService {

    private final RunbookRepository runbookRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final NotificationLogRepository notificationRepository;
    private final IncidentService incidentService;
    private final UrlSecurityValidator urlValidator;
    private final HttpClient httpClient;

    public RunbookService(
            RunbookRepository runbookRepository,
            MonitoredServiceRepository serviceRepository,
            NotificationLogRepository notificationRepository,
            IncidentService incidentService,
            UrlSecurityValidator urlValidator
    ) {
        this.runbookRepository = runbookRepository;
        this.serviceRepository = serviceRepository;
        this.notificationRepository = notificationRepository;
        this.incidentService = incidentService;
        this.urlValidator = urlValidator;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Transactional
    public RunbookView create(UUID tenantId, CreateRunbookRequest request) {
        if (request.serviceId() != null) {
            serviceRepository.findByIdAndTenantId(request.serviceId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Service not found"));
        }
        String webhook = request.actionWebhookUrl() != null && !request.actionWebhookUrl().isBlank()
                ? request.actionWebhookUrl().trim()
                : null;
        if (webhook != null) {
            urlValidator.validateOutboundUrl(webhook);
        }

        Runbook runbook = new Runbook(
                UUID.randomUUID(),
                tenantId,
                request.serviceId(),
                request.title().trim(),
                request.markdownSteps().trim(),
                request.actionLabel() != null && !request.actionLabel().isBlank()
                        ? request.actionLabel().trim()
                        : null,
                webhook,
                Instant.now()
        );
        runbookRepository.save(runbook);
        return toView(runbook);
    }

    @Transactional(readOnly = true)
    public List<RunbookView> list(UUID tenantId, UUID serviceId) {
        List<Runbook> runbooks = serviceId != null
                ? runbookRepository.findByTenantIdAndServiceIdOrderByCreatedAtDesc(tenantId, serviceId)
                : runbookRepository.findByTenantIdOrderByCreatedAtDesc(tenantId);
        return runbooks.stream().map(this::toView).toList();
    }

    @Transactional
    public void delete(UUID tenantId, UUID runbookId) {
        Runbook runbook = runbookRepository.findByIdAndTenantId(runbookId, tenantId)
                .orElseThrow(() -> new NotFoundException("Runbook not found"));
        runbookRepository.delete(runbook);
    }

    @Transactional
    public NotificationLogView execute(LiveOpsPrincipal actor, UUID runbookId, UUID incidentId) {
        Runbook runbook = runbookRepository.findByIdAndTenantId(runbookId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Runbook not found"));

        Instant now = Instant.now();
        String status = "EXECUTED";
        String detail = "Checklist runbook '" + runbook.getTitle() + "' triggered by " + actor.fullName();
        String target = runbook.getActionWebhookUrl() != null ? runbook.getActionWebhookUrl() : "CHECKLIST_ONLY";

        if (runbook.getActionWebhookUrl() != null) {
            try {
                String body = "{\"runbookId\":\"" + runbook.getId()
                        + "\",\"title\":\"" + runbook.getTitle().replace("\"", "\\\"")
                        + "\",\"actor\":\"" + actor.fullName().replace("\"", "\\\"")
                        + (incidentId != null ? "\",\"incidentId\":\"" + incidentId : "")
                        + "\"}";
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(runbook.getActionWebhookUrl()))
                        .timeout(Duration.ofSeconds(4))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
                HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
                status = resp.statusCode() >= 200 && resp.statusCode() < 300 ? "SENT" : "FAILED";
                detail = "Runbook action '" + (runbook.getActionLabel() != null ? runbook.getActionLabel() : runbook.getTitle())
                        + "' returned HTTP " + resp.statusCode();
            } catch (Exception ex) {
                status = "FAILED";
                detail = "Runbook webhook failed: " + ex.getMessage();
            }
        }

        UUID effectiveIncidentId = incidentId != null ? incidentId : UUID.randomUUID();
        NotificationLog log = null;
        if (incidentId != null) {
            log = notificationRepository.save(new NotificationLog(
                    UUID.randomUUID(),
                    actor.tenantId(),
                    incidentId,
                    "RUNBOOK",
                    target,
                    status,
                    detail,
                    now
            ));
            incidentService.postChatMessage(actor, incidentId, "[Runbook: " + runbook.getTitle() + "] " + detail);
        }

        return new NotificationLogView(
                log != null ? log.getId() : UUID.randomUUID(),
                effectiveIncidentId,
                "RUNBOOK",
                target,
                status,
                detail,
                now
        );
    }

    private RunbookView toView(Runbook r) {
        String serviceName = r.getServiceId() == null ? null :
                serviceRepository.findById(r.getServiceId()).map(MonitoredService::getName).orElse(null);
        return new RunbookView(
                r.getId(),
                r.getServiceId(),
                serviceName,
                r.getTitle(),
                r.getMarkdownSteps(),
                r.getActionLabel(),
                r.getActionWebhookUrl(),
                r.getCreatedAt()
        );
    }
}
