package com.liveops.service;

import com.liveops.domain.*;
import com.liveops.repository.*;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.IncidentDtos.*;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
public class IncidentService {

    private static final List<IncidentStatus> ACTIVE_STATUSES =
            List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED);
    private static final String INCIDENTS_TOPIC = "liveops.incidents";

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository eventRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final UserRepository userRepository;
    private final EscalationPolicyRepository policyRepository;
    private final NotificationLogRepository notificationRepository;
    private final OutboxService outboxService;
    private final NotificationDispatchService notificationDispatchService;
    private final RealtimeBroadcaster broadcaster;
    private final Counter incidentsCreatedCounter;
    private final Counter alertsDeduplicatedCounter;
    private final Counter slaBreachesCounter;
    private final HttpClient webhookClient;

    public IncidentService(
            IncidentRepository incidentRepository,
            IncidentEventRepository eventRepository,
            MonitoredServiceRepository serviceRepository,
            UserRepository userRepository,
            EscalationPolicyRepository policyRepository,
            NotificationLogRepository notificationRepository,
            OutboxService outboxService,
            NotificationDispatchService notificationDispatchService,
            RealtimeBroadcaster broadcaster,
            MeterRegistry meterRegistry
    ) {
        this.incidentRepository = incidentRepository;
        this.eventRepository = eventRepository;
        this.serviceRepository = serviceRepository;
        this.userRepository = userRepository;
        this.policyRepository = policyRepository;
        this.notificationRepository = notificationRepository;
        this.outboxService = outboxService;
        this.notificationDispatchService = notificationDispatchService;
        this.broadcaster = broadcaster;
        this.incidentsCreatedCounter = Counter.builder("liveops.incidents.created")
                .description("Total incidents created")
                .register(meterRegistry);
        this.alertsDeduplicatedCounter = Counter.builder("liveops.alerts.deduplicated")
                .description("Alerts collapsed into an existing active incident")
                .register(meterRegistry);
        this.slaBreachesCounter = Counter.builder("liveops.sla.breaches")
                .description("Total escalation/SLA breaches")
                .register(meterRegistry);
        this.webhookClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Transactional(readOnly = true)
    public List<IncidentView> listIncidents(UUID tenantId, IncidentStatus status) {
        List<Incident> incidents = status != null
                ? incidentRepository.findByTenantIdAndStatusOrderByUpdatedAtDesc(tenantId, status)
                : incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId);
        return incidents.stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public IncidentView getIncident(UUID tenantId, UUID incidentId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        return toView(incident);
    }

    @Transactional(readOnly = true)
    public List<IncidentEventView> listEvents(UUID tenantId, UUID incidentId) {
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        return eventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(incidentId, tenantId)
                .stream()
                .map(this::toEventView)
                .toList();
    }

    @Transactional
    public IncidentView createManualIncident(LiveOpsPrincipal actor, CreateIncidentRequest request) {
        if (request.serviceId() != null) {
            serviceRepository.findByIdAndTenantId(request.serviceId(), actor.tenantId())
                    .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        }

        String fingerprint = request.fingerprint() != null && !request.fingerprint().isBlank()
                ? request.fingerprint().trim()
                : null;

        if (fingerprint != null) {
            return ingestAlertInternal(
                    actor.tenantId(),
                    request.serviceId(),
                    request.title().trim(),
                    request.description(),
                    request.severity(),
                    IncidentSource.MANUAL,
                    fingerprint,
                    actor.userId(),
                    actor.fullName()
            );
        }

        Instant now = Instant.now();
        Incident incident = new Incident(
                UUID.randomUUID(),
                actor.tenantId(),
                request.serviceId(),
                request.title().trim(),
                request.description(),
                request.severity(),
                IncidentSource.MANUAL,
                null,
                actor.userId(),
                now
        );
        applySlaDeadlines(incident, now);
        incidentRepository.save(incident);
        incidentsCreatedCounter.increment();

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.CREATED,
                "Incident created manually: " + incident.getTitle(),
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_CREATED",
                INCIDENTS_TOPIC,
                incident.getTitle()
        );
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_CREATED");

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_CREATED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView ingestAlert(
            UUID tenantId,
            UUID serviceId,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentSource source,
            String fingerprint
    ) {
        String effectiveFingerprint = (fingerprint != null && !fingerprint.isBlank())
                ? fingerprint.trim()
                : source.name() + ":" + (serviceId != null ? serviceId : title.trim().toLowerCase());
        return ingestAlertInternal(
                tenantId,
                serviceId,
                title,
                description,
                severity != null ? severity : IncidentSeverity.HIGH,
                source,
                effectiveFingerprint,
                null,
                "LiveOps Monitor"
        );
    }

    @Transactional
    public void resolveHealthRecovery(UUID tenantId, UUID serviceId, String serviceName) {
        resolveByFingerprint(
                tenantId,
                "health-check:" + serviceId,
                "LiveOps Monitor",
                "Service '" + serviceName + "' recovered and passed health check"
        );
    }

    @Transactional
    public java.util.Optional<IncidentView> resolveByFingerprint(
            UUID tenantId,
            String fingerprint,
            String actorName,
            String reason
    ) {
        if (fingerprint == null || fingerprint.isBlank()) {
            return java.util.Optional.empty();
        }
        return incidentRepository.findFirstByTenantIdAndFingerprintAndStatusIn(tenantId, fingerprint.trim(), ACTIVE_STATUSES)
                .map(incident -> {
                    Instant now = Instant.now();
                    incident.resolve(now);
                    incidentRepository.save(incident);
                    String effectiveActor = actorName != null && !actorName.isBlank() ? actorName : "LiveOps Monitor";
                    String effectiveReason = reason != null && !reason.isBlank() ? reason : "Incident resolved automatically";
                    IncidentEvent event = saveEvent(
                            tenantId,
                            incident.getId(),
                            null,
                            effectiveActor,
                            IncidentEventType.RESOLVED,
                            effectiveReason,
                            now
                    );
                    outboxService.enqueue(
                            tenantId,
                            "INCIDENT",
                            incident.getId(),
                            "INCIDENT_RESOLVED",
                            INCIDENTS_TOPIC,
                            effectiveReason
                    );
                    IncidentView view = toView(incident);
                    broadcastIncidentUpdate("INCIDENT_RESOLVED", view, toEventView(event));
                    return view;
                });
    }

    @Transactional
    public IncidentView acknowledge(LiveOpsPrincipal actor, UUID incidentId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        try {
            incident.acknowledge(now);
        } catch (IllegalStateException ex) {
            throw new BadRequestException(ex.getMessage());
        }
        if (incident.getAssignedToId() == null) {
            incident.assignTo(actor.userId(), now);
        }
        incidentRepository.save(incident);

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.ACKNOWLEDGED,
                actor.fullName() + " acknowledged the incident",
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_ACKNOWLEDGED",
                INCIDENTS_TOPIC,
                incident.getTitle()
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_UPDATED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView assign(LiveOpsPrincipal actor, UUID incidentId, UUID assigneeId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        User assignee = userRepository.findByIdAndTenantId(assigneeId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Assignee not found in organization"));

        Instant now = Instant.now();
        incident.assignTo(assignee.getId(), now);
        incidentRepository.save(incident);

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.ASSIGNED,
                "Assigned to " + assignee.getFullName(),
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_ASSIGNED",
                INCIDENTS_TOPIC,
                "Assigned to " + assignee.getFullName()
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_UPDATED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView resolve(LiveOpsPrincipal actor, UUID incidentId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        incident.resolve(now);
        incidentRepository.save(incident);

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.RESOLVED,
                actor.fullName() + " marked the incident as resolved",
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_RESOLVED",
                INCIDENTS_TOPIC,
                incident.getTitle()
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_RESOLVED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentEventView postChatMessage(LiveOpsPrincipal actor, UUID incidentId, String message) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.CHAT_MESSAGE,
                message.trim(),
                now
        );

        IncidentEventView eventView = toEventView(event);
        broadcaster.broadcast(
                "/topic/tenants/" + actor.tenantId() + "/incidents/" + incident.getId() + "/chat",
                eventView
        );
        broadcastIncidentUpdate("INCIDENT_CHAT", toView(incident), eventView);
        return eventView;
    }

    @Transactional
    public void escalateOverdueIncident(UUID incidentId) {
        Incident incident = incidentRepository.findById(incidentId).orElse(null);
        if (incident == null || incident.isEscalated() || incident.getStatus() != IncidentStatus.OPEN) {
            return;
        }

        Instant now = Instant.now();
        incident.markEscalated(now);

        var policyOpt = policyRepository.findFirstByTenantIdAndEnabledTrueOrderByCreatedAtDesc(incident.getTenantId());
        String escalationDetail = "Incident escalated due to missed acknowledgement SLA";
        if (policyOpt.isPresent()) {
            EscalationPolicy policy = policyOpt.get();
            if (policy.getEscalateToUserId() != null) {
                incident.assignTo(policy.getEscalateToUserId(), now);
                String targetName = userRepository.findById(policy.getEscalateToUserId())
                        .map(User::getFullName)
                        .orElse("On-call");
                escalationDetail = "Escalated via policy '" + policy.getName() + "' to " + targetName;
            } else {
                escalationDetail = "Escalated via policy '" + policy.getName() + "'";
            }
            if (policy.getWebhookUrl() != null && !policy.getWebhookUrl().isBlank()) {
                dispatchEscalationWebhook(incident, policy.getWebhookUrl(), now);
            }
        }

        incidentRepository.save(incident);
        slaBreachesCounter.increment();

        IncidentEvent event = saveEvent(
                incident.getTenantId(),
                incident.getId(),
                null,
                "LiveOps Escalation",
                IncidentEventType.ESCALATED,
                escalationDetail,
                now
        );
        outboxService.enqueue(
                incident.getTenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_ESCALATED",
                INCIDENTS_TOPIC,
                escalationDetail
        );
        notificationRepository.save(new NotificationLog(
                UUID.randomUUID(),
                incident.getTenantId(),
                incident.getId(),
                "ESCALATION",
                incident.getTitle(),
                "SENT",
                escalationDetail,
                now
        ));
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_ESCALATED");

        broadcastIncidentUpdate("INCIDENT_UPDATED", toView(incident), toEventView(event));
    }

    @Transactional
    public void markSlaBreached(UUID incidentId) {
        Incident incident = incidentRepository.findById(incidentId).orElse(null);
        if (incident == null || incident.isSlaBreached() || incident.getStatus() == IncidentStatus.RESOLVED) {
            return;
        }

        Instant now = Instant.now();
        incident.markSlaBreached(now);
        incidentRepository.save(incident);
        slaBreachesCounter.increment();

        IncidentEvent event = saveEvent(
                incident.getTenantId(),
                incident.getId(),
                null,
                "LiveOps SLA Monitor",
                IncidentEventType.SLA_BREACHED,
                "Resolution SLA deadline breached for incident: " + incident.getTitle(),
                now
        );
        outboxService.enqueue(
                incident.getTenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_SLA_BREACHED",
                INCIDENTS_TOPIC,
                incident.getTitle()
        );
        broadcastIncidentUpdate("INCIDENT_UPDATED", toView(incident), toEventView(event));
    }

    private IncidentView ingestAlertInternal(
            UUID tenantId,
            UUID serviceId,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentSource source,
            String fingerprint,
            UUID actorId,
            String actorName
    ) {
        Instant now = Instant.now();
        var existingOpt = incidentRepository.findFirstByTenantIdAndFingerprintAndStatusIn(
                tenantId, fingerprint, ACTIVE_STATUSES
        );

        if (existingOpt.isPresent()) {
            Incident existing = existingOpt.get();
            existing.incrementAlertCount(now);
            incidentRepository.save(existing);
            alertsDeduplicatedCounter.increment();

            IncidentEvent event = saveEvent(
                    tenantId,
                    existing.getId(),
                    actorId,
                    actorName,
                    IncidentEventType.ALERT_CORRELATED,
                    "Correlated repeat alert (#" + existing.getAlertCount() + "): " + title,
                    now
            );
            outboxService.enqueue(
                    tenantId,
                    "INCIDENT",
                    existing.getId(),
                    "ALERT_CORRELATED",
                    INCIDENTS_TOPIC,
                    "Alert #" + existing.getAlertCount() + " correlated: " + title
            );
            IncidentView view = toView(existing);
            broadcastIncidentUpdate("INCIDENT_UPDATED", view, toEventView(event));
            return view;
        }

        Incident incident = new Incident(
                UUID.randomUUID(),
                tenantId,
                serviceId,
                title,
                description,
                severity,
                source,
                fingerprint,
                actorId,
                now
        );
        applySlaDeadlines(incident, now);
        incidentRepository.save(incident);
        incidentsCreatedCounter.increment();

        IncidentEvent event = saveEvent(
                tenantId,
                incident.getId(),
                actorId,
                actorName,
                IncidentEventType.CREATED,
                "Incident opened via " + source.name() + ": " + title,
                now
        );
        outboxService.enqueue(
                tenantId,
                "INCIDENT",
                incident.getId(),
                "INCIDENT_CREATED",
                INCIDENTS_TOPIC,
                title
        );
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_CREATED");

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_CREATED", view, toEventView(event));
        return view;
    }

    private void applySlaDeadlines(Incident incident, Instant now) {
        var policyOpt = policyRepository.findFirstByTenantIdAndEnabledTrueOrderByCreatedAtDesc(incident.getTenantId());
        int ackMinutes;
        int resolveMinutes;
        if (policyOpt.isPresent()) {
            ackMinutes = policyOpt.get().getAckTimeoutMinutes();
            resolveMinutes = policyOpt.get().getResolveSlaMinutes();
        } else {
            ackMinutes = switch (incident.getSeverity()) {
                case CRITICAL -> 5;
                case HIGH -> 15;
                case MEDIUM -> 30;
                case LOW -> 60;
            };
            resolveMinutes = switch (incident.getSeverity()) {
                case CRITICAL -> 30;
                case HIGH -> 120;
                case MEDIUM -> 240;
                case LOW -> 480;
            };
        }
        incident.setSlaDeadlines(
                now.plusSeconds(ackMinutes * 60L),
                now.plusSeconds(resolveMinutes * 60L)
        );
    }

    private void dispatchEscalationWebhook(Incident incident, String webhookUrl, Instant now) {
        try {
            String body = "{\"incidentId\":\"" + incident.getId()
                    + "\",\"title\":\"" + incident.getTitle().replace("\"", "\\\"")
                    + "\",\"severity\":\"" + incident.getSeverity() + "\"}";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(webhookUrl))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<Void> resp = webhookClient.send(req, HttpResponse.BodyHandlers.discarding());
            notificationRepository.save(new NotificationLog(
                    UUID.randomUUID(),
                    incident.getTenantId(),
                    incident.getId(),
                    "WEBHOOK",
                    webhookUrl,
                    resp.statusCode() >= 200 && resp.statusCode() < 300 ? "SENT" : "FAILED",
                    "HTTP " + resp.statusCode(),
                    now
            ));
        } catch (Exception ex) {
            notificationRepository.save(new NotificationLog(
                    UUID.randomUUID(),
                    incident.getTenantId(),
                    incident.getId(),
                    "WEBHOOK",
                    webhookUrl,
                    "FAILED",
                    ex.getMessage(),
                    now
            ));
        }
    }

    private IncidentEvent saveEvent(
            UUID tenantId,
            UUID incidentId,
            UUID actorId,
            String actorName,
            IncidentEventType type,
            String message,
            Instant now
    ) {
        IncidentEvent event = new IncidentEvent(
                UUID.randomUUID(),
                tenantId,
                incidentId,
                actorId,
                actorName,
                type,
                message,
                now
        );
        return eventRepository.save(event);
    }

    private void broadcastIncidentUpdate(String action, IncidentView incident, IncidentEventView latestEvent) {
        broadcaster.broadcast(
                "/topic/tenants/" + incident.tenantId() + "/incidents",
                new RealtimeIncidentMessage(action, incident, latestEvent)
        );
    }

    private IncidentView toView(Incident incident) {
        String serviceName = incident.getServiceId() == null ? null :
                serviceRepository.findById(incident.getServiceId()).map(MonitoredService::getName).orElse(null);
        String assigneeName = incident.getAssignedToId() == null ? null :
                userRepository.findById(incident.getAssignedToId()).map(User::getFullName).orElse(null);

        return new IncidentView(
                incident.getId(),
                incident.getTenantId(),
                incident.getServiceId(),
                serviceName,
                incident.getTitle(),
                incident.getDescription(),
                incident.getSeverity(),
                incident.getStatus(),
                incident.getSource(),
                incident.getFingerprint(),
                incident.getAssignedToId(),
                assigneeName,
                incident.getCreatedById(),
                incident.getAlertCount(),
                incident.getAcknowledgedAt(),
                incident.getResolvedAt(),
                incident.getAckDueAt(),
                incident.getResolveDueAt(),
                incident.isEscalated(),
                incident.isSlaBreached(),
                incident.getCreatedAt(),
                incident.getUpdatedAt()
        );
    }

    private IncidentEventView toEventView(IncidentEvent event) {
        return new IncidentEventView(
                event.getId(),
                event.getIncidentId(),
                event.getActorId(),
                event.getActorName(),
                event.getEventType(),
                event.getMessage(),
                event.getCreatedAt()
        );
    }
}
