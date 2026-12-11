package com.liveops.service;

import com.liveops.domain.*;
import com.liveops.modules.alerts.AlertDtos.AlertRecordView;
import com.liveops.modules.alerts.AlertEngineProperties;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.alerts.SeverityCalculator;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.collaboration.CollaborationDtos.RoomEventBroadcast;
import com.liveops.modules.collaboration.CollaborationDtos.RoomParticipantView;
import com.liveops.modules.collaboration.IncidentRoomPresenceStore;
import com.liveops.modules.shared.ShortLivedStateStore;
import com.liveops.repository.*;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.OperationsDtos.NotificationLogView;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class IncidentService {

    private static final List<IncidentStatus> ACTIVE_STATUSES =
            List.of(IncidentStatus.OPEN, IncidentStatus.ACKNOWLEDGED, IncidentStatus.INVESTIGATING);
    private static final String INCIDENTS_TOPIC = "liveops.incidents";

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository eventRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final UserRepository userRepository;
    private final EscalationPolicyRepository policyRepository;
    private final NotificationLogRepository notificationRepository;
    private final AlertRecordRepository alertRecordRepository;
    private final ServiceDependencyService dependencyService;
    private final SeverityCalculator severityCalculator;
    private final AlertEngineProperties alertProperties;
    private final OutboxService outboxService;
    private final NotificationDispatchService notificationDispatchService;
    private final AuditService auditService;
    private final RealtimeBroadcaster broadcaster;
    private final TransactionTemplate requiresNewTx;
    private final ShortLivedStateStore shortLivedStateStore;
    private final IncidentRoomPresenceStore roomPresenceStore;
    private final Counter incidentsCreatedCounter;
    private final Counter alertsDeduplicatedCounter;
    private final Counter slaBreachesCounter;
    private final HttpClient webhookClient;
    private final ConcurrentHashMap<String, Object> correlationLocks = new ConcurrentHashMap<>();

    public IncidentService(
            IncidentRepository incidentRepository,
            IncidentEventRepository eventRepository,
            MonitoredServiceRepository serviceRepository,
            UserRepository userRepository,
            EscalationPolicyRepository policyRepository,
            NotificationLogRepository notificationRepository,
            AlertRecordRepository alertRecordRepository,
            ServiceDependencyService dependencyService,
            SeverityCalculator severityCalculator,
            AlertEngineProperties alertProperties,
            OutboxService outboxService,
            NotificationDispatchService notificationDispatchService,
            AuditService auditService,
            RealtimeBroadcaster broadcaster,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry
    ) {
        this(incidentRepository, eventRepository, serviceRepository, userRepository, policyRepository,
                notificationRepository, alertRecordRepository, dependencyService, severityCalculator,
                alertProperties, outboxService, notificationDispatchService, auditService, broadcaster,
                transactionManager, meterRegistry, null, null);
    }

    @Autowired
    public IncidentService(
            IncidentRepository incidentRepository,
            IncidentEventRepository eventRepository,
            MonitoredServiceRepository serviceRepository,
            UserRepository userRepository,
            EscalationPolicyRepository policyRepository,
            NotificationLogRepository notificationRepository,
            AlertRecordRepository alertRecordRepository,
            ServiceDependencyService dependencyService,
            SeverityCalculator severityCalculator,
            AlertEngineProperties alertProperties,
            OutboxService outboxService,
            NotificationDispatchService notificationDispatchService,
            AuditService auditService,
            RealtimeBroadcaster broadcaster,
            PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry,
            ShortLivedStateStore shortLivedStateStore,
            IncidentRoomPresenceStore roomPresenceStore
    ) {
        this.incidentRepository = incidentRepository;
        this.eventRepository = eventRepository;
        this.serviceRepository = serviceRepository;
        this.userRepository = userRepository;
        this.policyRepository = policyRepository;
        this.notificationRepository = notificationRepository;
        this.alertRecordRepository = alertRecordRepository;
        this.dependencyService = dependencyService;
        this.severityCalculator = severityCalculator;
        this.alertProperties = alertProperties;
        this.outboxService = outboxService;
        this.notificationDispatchService = notificationDispatchService;
        this.auditService = auditService;
        this.broadcaster = broadcaster;
        this.shortLivedStateStore = shortLivedStateStore;
        this.roomPresenceStore = roomPresenceStore;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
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
        return listIncidents(tenantId, status, null, null, null);
    }

    @Transactional(readOnly = true)
    public List<IncidentView> listIncidents(
            UUID tenantId,
            IncidentStatus status,
            IncidentSeverity severity,
            UUID serviceId,
            String search
    ) {
        List<Incident> incidents = (status == null && severity == null && serviceId == null)
                ? incidentRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId)
                : incidentRepository.searchIncidents(tenantId, status, severity, serviceId);
        String needle = search != null && !search.isBlank() ? search.trim().toLowerCase(Locale.ROOT) : null;
        return incidents.stream()
                .map(this::toView)
                .filter(v -> needle == null
                        || v.title().toLowerCase(Locale.ROOT).contains(needle)
                        || (v.serviceName() != null && v.serviceName().toLowerCase(Locale.ROOT).contains(needle))
                        || (v.fingerprint() != null && v.fingerprint().toLowerCase(Locale.ROOT).contains(needle)))
                .toList();
    }

    @Transactional(readOnly = true)
    public IncidentView getIncident(UUID tenantId, UUID incidentId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        return toView(incident);
    }

    @Transactional(readOnly = true)
    public List<IncidentEventView> listEvents(UUID tenantId, UUID incidentId) {
        return listEvents(tenantId, incidentId, null);
    }

    @Transactional(readOnly = true)
    public List<IncidentEventView> listEvents(UUID tenantId, UUID incidentId, Instant after) {
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        List<IncidentEvent> rows = after == null
                ? eventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(incidentId, tenantId)
                : eventRepository.findByIncidentIdAndTenantIdAndCreatedAtAfterOrderByCreatedAtAsc(incidentId, tenantId, after);
        return rows.stream()
                .map(this::toEventView)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AlertRecordView> listIncidentAlerts(UUID tenantId, UUID incidentId) {
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        return alertRecordRepository.findByTenantIdAndIncidentIdOrderByReceivedAtDesc(
                        tenantId, incidentId, PageRequest.of(0, 100))
                .stream()
                .map(a -> new AlertRecordView(
                        a.getId(), a.getTenantId(), a.getApplicationId(), a.getServiceId(), a.getIncidentId(),
                        a.getIdempotencyKey(), a.getFingerprint(), a.getGroupKey(), a.getSource(), a.getStatus(),
                        a.getSeverity(), a.getAlertName(), a.getSummary(), a.getDescription(),
                        a.getLabelsJson(), a.getAnnotationsJson(), a.getGeneratorUrl(),
                        a.getStartsAt(), a.getEndsAt(), a.getReceivedAt(), false
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<NotificationLogView> listIncidentNotifications(UUID tenantId, UUID incidentId) {
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        return notificationRepository.findByIncidentIdAndTenantIdOrderByCreatedAtDesc(incidentId, tenantId)
                .stream()
                .map(n -> new NotificationLogView(
                        n.getId(), n.getIncidentId(), n.getChannel(), n.getTarget(), n.getStatus(), n.getDetail(), n.getCreatedAt()
                ))
                .toList();
    }

    @Transactional
    public IncidentView createManualIncident(LiveOpsPrincipal actor, CreateIncidentRequest request) {
        MonitoredService service = null;
        if (request.serviceId() != null) {
            service = serviceRepository.findByIdAndTenantId(request.serviceId(), actor.tenantId())
                    .orElseThrow(() -> new NotFoundException("Monitored service not found"));
        }

        String fingerprint = request.fingerprint() != null && !request.fingerprint().isBlank()
                ? request.fingerprint().trim()
                : null;

        if (fingerprint != null) {
            String lockKey = actor.tenantId() + ":" + fingerprint;
            synchronized (lockFor(lockKey)) {
                return ingestAlertInternal(
                        actor.tenantId(),
                        request.serviceId(),
                        request.title().trim(),
                        request.description(),
                        request.severity(),
                        IncidentSource.MANUAL,
                        fingerprint,
                        service != null ? "svc:" + service.getId() : null,
                        actor.userId(),
                        actor.fullName()
                );
            }
        }

        Instant now = Instant.now();
        Incident incident = new Incident(
                UUID.randomUUID(),
                actor.tenantId(),
                request.serviceId(),
                request.title().trim(),
                request.description(),
                computeEffectiveSeverity(actor.tenantId(), service, request.severity(), 1),
                IncidentSource.MANUAL,
                null,
                actor.userId(),
                now
        );
        if (service != null) {
            incident.setGroupKey("svc:" + service.getId());
        }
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
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_CREATED",
                "INCIDENT",
                incident.getId().toString(),
                incident.getTitle()
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_CREATED", view, toEventView(event));
        return view;
    }

    public IncidentView ingestAlert(
            UUID tenantId,
            UUID serviceId,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentSource source,
            String fingerprint
    ) {
        return ingestAlert(tenantId, serviceId, title, description, severity, source, fingerprint, null);
    }

    public IncidentView ingestAlert(
            UUID tenantId,
            UUID serviceId,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentSource source,
            String fingerprint,
            String groupKey
    ) {
        String effectiveFingerprint = (fingerprint != null && !fingerprint.isBlank())
                ? fingerprint.trim()
                : source.name() + ":" + (serviceId != null ? serviceId : title.trim().toLowerCase(Locale.ROOT));
        String effectiveGroupKey = (groupKey != null && !groupKey.isBlank())
                ? groupKey.trim()
                : (serviceId != null ? "svc:" + serviceId : null);

        // Lock on group/service correlation bucket so simultaneous alerts merge cleanly after commit
        String lockKey = tenantId + ":" + (effectiveGroupKey != null ? effectiveGroupKey : effectiveFingerprint);
        synchronized (lockFor(lockKey)) {
            return requiresNewTx.execute(tx -> ingestAlertInternal(
                    tenantId,
                    serviceId,
                    title,
                    description,
                    severity != null ? severity : IncidentSeverity.HIGH,
                    source,
                    effectiveFingerprint,
                    effectiveGroupKey,
                    null,
                    "LiveOps Monitor"
            ));
        }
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
                    notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_RESOLVED");
                    auditService.record(
                            tenantId,
                            null,
                            effectiveActor,
                            "INCIDENT_AUTO_RESOLVED",
                            "INCIDENT",
                            incident.getId().toString(),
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
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_ACKNOWLEDGED",
                "INCIDENT",
                incident.getId().toString(),
                "Acknowledged from OPEN"
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_UPDATED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView startInvestigation(LiveOpsPrincipal actor, UUID incidentId, String note) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        try {
            incident.startInvestigation(now);
        } catch (IllegalStateException ex) {
            throw new BadRequestException(ex.getMessage());
        }
        if (incident.getAssignedToId() == null) {
            incident.assignTo(actor.userId(), now);
        }
        incidentRepository.save(incident);

        String message = (note != null && !note.isBlank())
                ? actor.fullName() + " started investigation: " + note.trim()
                : actor.fullName() + " moved incident to INVESTIGATING";

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.INVESTIGATION_STARTED,
                message,
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_INVESTIGATING",
                INCIDENTS_TOPIC,
                message
        );
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_INVESTIGATING",
                "INCIDENT",
                incident.getId().toString(),
                message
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
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_ASSIGNED");
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_ASSIGNED",
                "INCIDENT",
                incident.getId().toString(),
                "Assigned to " + assignee.getEmail()
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_UPDATED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView resolve(LiveOpsPrincipal actor, UUID incidentId) {
        return resolve(actor, incidentId, null);
    }

    @Transactional
    public IncidentView resolve(LiveOpsPrincipal actor, UUID incidentId, String resolutionNote) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        try {
            incident.resolve(now);
        } catch (IllegalStateException ex) {
            throw new BadRequestException(ex.getMessage());
        }
        incidentRepository.save(incident);

        String message = (resolutionNote != null && !resolutionNote.isBlank())
                ? actor.fullName() + " marked the incident as resolved: " + resolutionNote.trim()
                : actor.fullName() + " marked the incident as resolved";

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.RESOLVED,
                message,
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
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_RESOLVED");
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_RESOLVED",
                "INCIDENT",
                incident.getId().toString(),
                message
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_RESOLVED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentView reopen(LiveOpsPrincipal actor, UUID incidentId, String reason) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        Instant now = Instant.now();
        try {
            incident.reopen(now);
        } catch (IllegalStateException ex) {
            throw new BadRequestException(ex.getMessage());
        }
        applySlaDeadlines(incident, now);
        incidentRepository.save(incident);

        String message = (reason != null && !reason.isBlank())
                ? actor.fullName() + " reopened the incident: " + reason.trim()
                : actor.fullName() + " reopened the resolved incident";

        IncidentEvent event = saveEvent(
                actor.tenantId(),
                incident.getId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.REOPENED,
                message,
                now
        );
        outboxService.enqueue(
                actor.tenantId(),
                "INCIDENT",
                incident.getId(),
                "INCIDENT_REOPENED",
                INCIDENTS_TOPIC,
                message
        );
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_REOPENED");
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "INCIDENT_REOPENED",
                "INCIDENT",
                incident.getId().toString(),
                message
        );

        IncidentView view = toView(incident);
        broadcastIncidentUpdate("INCIDENT_REOPENED", view, toEventView(event));
        return view;
    }

    @Transactional
    public IncidentEventView addInvestigationNote(LiveOpsPrincipal actor, UUID incidentId, String note) {
        return addInvestigationNote(actor, incidentId, note, null);
    }

    @Transactional
    public IncidentEventView addInvestigationNote(
            LiveOpsPrincipal actor,
            UUID incidentId,
            String note,
            String clientMessageId
    ) {
        return saveIdempotentMessageEvent(actor, incidentId, IncidentEventType.NOTE_ADDED, note.trim(), clientMessageId, "INCIDENT_NOTE_ADDED", "INCIDENT_UPDATED");
    }

    @Transactional
    public IncidentEventView postChatMessage(LiveOpsPrincipal actor, UUID incidentId, String message) {
        return postChatMessage(actor, incidentId, message, null);
    }

    @Transactional
    public IncidentEventView postChatMessage(
            LiveOpsPrincipal actor,
            UUID incidentId,
            String message,
            String clientMessageId
    ) {
        return saveIdempotentMessageEvent(actor, incidentId, IncidentEventType.CHAT_MESSAGE, message.trim(), clientMessageId, null, "INCIDENT_CHAT");
    }

    private IncidentEventView saveIdempotentMessageEvent(
            LiveOpsPrincipal actor,
            UUID incidentId,
            IncidentEventType eventType,
            String content,
            String rawClientMsgId,
            String auditAction,
            String broadcastAction
    ) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        String clientMessageId = (rawClientMsgId != null && !rawClientMsgId.isBlank()) ? rawClientMsgId.trim() : null;
        if (clientMessageId != null) {
            var existing = eventRepository.findByTenantIdAndIncidentIdAndClientMessageId(
                    actor.tenantId(), incidentId, clientMessageId);
            if (existing.isPresent()) {
                return toEventView(existing.get());
            }
            if (shortLivedStateStore != null) {
                // Fast short-lived check; authoritative unique constraint catches concurrent races below
                shortLivedStateStore.putIfAbsent(
                        "inc_evt:" + actor.tenantId() + ":" + incidentId + ":" + clientMessageId,
                        "1",
                        Duration.ofMinutes(10)
                );
            }
        }

        IncidentEvent savedEvent;
        if (clientMessageId != null) {
            try {
                savedEvent = requiresNewTx.execute(status -> eventRepository.saveAndFlush(new IncidentEvent(
                        UUID.randomUUID(),
                        actor.tenantId(),
                        incident.getId(),
                        actor.userId(),
                        actor.fullName(),
                        eventType,
                        content,
                        clientMessageId,
                        null,
                        Instant.now()
                )));
            } catch (DataIntegrityViolationException duplicate) {
                IncidentEvent winner = requiresNewTx.execute(status -> eventRepository
                        .findByTenantIdAndIncidentIdAndClientMessageId(actor.tenantId(), incidentId, clientMessageId)
                        .orElseThrow(() -> duplicate));
                return toEventView(winner);
            }
        } else {
            savedEvent = saveEvent(
                    actor.tenantId(),
                    incident.getId(),
                    actor.userId(),
                    actor.fullName(),
                    eventType,
                    content,
                    Instant.now()
            );
        }

        if (auditAction != null) {
            auditService.record(
                    actor.tenantId(),
                    actor.userId(),
                    actor.email(),
                    auditAction,
                    "INCIDENT",
                    incident.getId().toString(),
                    "Added investigation note"
            );
        }

        IncidentEventView eventView = toEventView(savedEvent);
        if (eventType == IncidentEventType.CHAT_MESSAGE) {
            broadcaster.broadcast(
                    "/topic/tenants/" + actor.tenantId() + "/incidents/" + incident.getId() + "/chat",
                    eventView
            );
        }
        broadcastIncidentUpdate(broadcastAction, toView(incident), eventView);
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
        auditService.record(
                incident.getTenantId(),
                null,
                "sla-scheduler",
                "INCIDENT_ESCALATED",
                "INCIDENT",
                incident.getId().toString(),
                escalationDetail
        );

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
        notificationDispatchService.notifyOnIncidentEvent(incident, "INCIDENT_SLA_BREACHED");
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
            String groupKey,
            UUID actorId,
            String actorName
    ) {
        Instant now = Instant.now();
        MonitoredService service = serviceId == null ? null :
                serviceRepository.findByIdAndTenantId(serviceId, tenantId).orElse(null);

        var existingOpt = incidentRepository.findFirstByTenantIdAndFingerprintAndStatusIn(
                tenantId, fingerprint, ACTIVE_STATUSES
        );

        // Alert grouping & correlation window: fold related alerts sharing (serviceId, groupKey) inside window
        if (existingOpt.isEmpty() && serviceId != null && groupKey != null && !groupKey.isBlank()) {
            int windowMins = Math.max(1, alertProperties.correlationWindowMinutes());
            Instant windowCutoff = now.minus(windowMins, ChronoUnit.MINUTES);
            existingOpt = incidentRepository
                    .findFirstByTenantIdAndServiceIdAndGroupKeyAndStatusInAndUpdatedAtAfterOrderByUpdatedAtDesc(
                            tenantId, serviceId, groupKey, ACTIVE_STATUSES, windowCutoff
                    );
        }

        if (existingOpt.isPresent()) {
            Incident existing = existingOpt.get();
            existing.incrementAlertCount(now);
            IncidentSeverity candidateSeverity = computeEffectiveSeverity(
                    tenantId, service, severity, existing.getAlertCount());
            boolean upgraded = existing.escalateSeverity(candidateSeverity, now);
            incidentRepository.save(existing);
            alertsDeduplicatedCounter.increment();

            IncidentEvent event = saveEvent(
                    tenantId,
                    existing.getId(),
                    actorId,
                    actorName,
                    IncidentEventType.ALERT_CORRELATED,
                    "Correlated repeat alert (#" + existing.getAlertCount() + "): " + title
                            + (upgraded ? " [severity escalated to " + existing.getSeverity() + "]" : ""),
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

        IncidentSeverity calculatedSeverity = computeEffectiveSeverity(tenantId, service, severity, 1);
        Incident incident = new Incident(
                UUID.randomUUID(),
                tenantId,
                serviceId,
                title,
                description,
                calculatedSeverity,
                source,
                fingerprint,
                actorId,
                now
        );
        incident.setGroupKey(groupKey);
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

    private IncidentSeverity computeEffectiveSeverity(
            UUID tenantId,
            MonitoredService service,
            IncidentSeverity baseSeverity,
            int alertCount
    ) {
        int blastCount = 0;
        if (service != null) {
            blastCount = dependencyService.computeBlastRadius(tenantId, service.getId())
                    .impactedServices()
                    .size();
        }
        return severityCalculator.calculate(baseSeverity, service, blastCount, alertCount);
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

    private Object lockFor(String key) {
        if (correlationLocks.size() > 1024) {
            correlationLocks.clear();
        }
        return correlationLocks.computeIfAbsent(key, ignored -> new Object());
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
        List<RoomParticipantView> participants = roomPresenceStore != null
                ? roomPresenceStore.listParticipants(incident.tenantId(), incident.id())
                : List.of();
        broadcaster.broadcast(
                "/topic/tenants/" + incident.tenantId() + "/incidents/" + incident.id(),
                new RoomEventBroadcast(
                        action,
                        incident.id(),
                        incident,
                        latestEvent,
                        null,
                        participants,
                        null,
                        Instant.now()
                )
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
                incident.getGroupKey(),
                incident.getAssignedToId(),
                assigneeName,
                incident.getCreatedById(),
                incident.getAlertCount(),
                incident.getReopenedCount(),
                incident.getAcknowledgedAt(),
                incident.getInvestigatingAt(),
                incident.getResolvedAt(),
                incident.getLastReopenedAt(),
                incident.getAckDueAt(),
                incident.getResolveDueAt(),
                incident.isEscalated(),
                incident.isSlaBreached(),
                incident.getVersion(),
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
