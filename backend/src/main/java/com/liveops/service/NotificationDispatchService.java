package com.liveops.service;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.NotificationChannelEntity;
import com.liveops.domain.NotificationLog;
import com.liveops.repository.NotificationChannelRepository;
import com.liveops.repository.NotificationLogRepository;
import com.liveops.web.dto.OperationsDtos.CreateNotificationChannelRequest;
import com.liveops.web.dto.OperationsDtos.NotificationChannelView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;

@Service
public class NotificationDispatchService {

    private final NotificationChannelRepository channelRepository;
    private final NotificationLogRepository logRepository;
    private final UrlSecurityValidator urlValidator;
    private final HttpClient httpClient;

    public NotificationDispatchService(
            NotificationChannelRepository channelRepository,
            NotificationLogRepository logRepository,
            UrlSecurityValidator urlValidator
    ) {
        this.channelRepository = channelRepository;
        this.logRepository = logRepository;
        this.urlValidator = urlValidator;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Transactional
    public NotificationChannelView createChannel(UUID tenantId, CreateNotificationChannelRequest request) {
        String type = request.channelType().trim().toUpperCase(Locale.ROOT);
        if (!type.equals("WEBHOOK") && !type.equals("SLACK") && !type.equals("EMAIL")) {
            throw new BadRequestException("channelType must be WEBHOOK, SLACK, or EMAIL");
        }
        String target = request.target().trim();
        if (type.equals("WEBHOOK") || type.equals("SLACK")) {
            urlValidator.validateOutboundUrl(target);
        }

        NotificationChannelEntity entity = new NotificationChannelEntity(
                UUID.randomUUID(),
                tenantId,
                request.name().trim(),
                type,
                target,
                request.minSeverity(),
                Instant.now()
        );
        channelRepository.save(entity);
        return toView(entity);
    }

    @Transactional(readOnly = true)
    public List<NotificationChannelView> listChannels(UUID tenantId) {
        return channelRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public NotificationChannelView toggleChannel(UUID tenantId, UUID channelId, boolean enabled) {
        NotificationChannelEntity ch = channelRepository.findByIdAndTenantId(channelId, tenantId)
                .orElseThrow(() -> new NotFoundException("Notification channel not found"));
        ch.setEnabled(enabled);
        channelRepository.save(ch);
        return toView(ch);
    }

    @Transactional
    public void notifyOnIncidentEvent(Incident incident, String eventLabel) {
        List<NotificationChannelEntity> channels = channelRepository
                .findByTenantIdAndEnabledTrue(incident.getTenantId());
        if (channels.isEmpty()) {
            return;
        }

        int incidentRank = severityRank(incident.getSeverity());
        Instant now = Instant.now();

        for (NotificationChannelEntity ch : channels) {
            if (incidentRank < severityRank(ch.getMinSeverity())) {
                continue;
            }
            if ("EMAIL".equals(ch.getChannelType())) {
                logRepository.save(new NotificationLog(
                        UUID.randomUUID(),
                        incident.getTenantId(),
                        incident.getId(),
                        "EMAIL",
                        ch.getTarget(),
                        "SENT",
                        eventLabel + ": [" + incident.getSeverity() + "] " + incident.getTitle(),
                        now
                ));
            } else {
                dispatchHttpAsync(ch, incident, eventLabel);
            }
        }
    }

    private void dispatchHttpAsync(NotificationChannelEntity ch, Incident incident, String eventLabel) {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            executor.submit(() -> {
                Instant now = Instant.now();
                String status = "FAILED";
                String detail = "";
                String safeTitle = incident.getTitle().replace("\"", "\\\"");
                String payload = "SLACK".equals(ch.getChannelType())
                        ? "{\"text\":\"[LiveOps " + eventLabel + "] *" + incident.getSeverity() + "*: " + safeTitle + "\"}"
                        : "{\"event\":\"" + eventLabel + "\",\"incidentId\":\"" + incident.getId()
                        + "\",\"severity\":\"" + incident.getSeverity() + "\",\"title\":\"" + safeTitle + "\"}";

                int maxAttempts = 2;
                for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                    try {
                        HttpRequest req = HttpRequest.newBuilder()
                                .uri(URI.create(ch.getTarget()))
                                .timeout(Duration.ofSeconds(3))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(payload))
                                .build();
                        HttpResponse<Void> resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding());
                        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                            status = "SENT";
                            detail = ch.getName() + " HTTP " + resp.statusCode() + " (attempt " + attempt + ")";
                            break;
                        }
                        detail = ch.getName() + " HTTP " + resp.statusCode() + " (attempt " + attempt + ")";
                    } catch (Exception ex) {
                        detail = ch.getName() + " attempt " + attempt + ": " + ex.getMessage();
                    }
                    if (attempt < maxAttempts) {
                        try {
                            Thread.sleep(150L * attempt);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                logRepository.save(new NotificationLog(
                        UUID.randomUUID(),
                        incident.getTenantId(),
                        incident.getId(),
                        ch.getChannelType(),
                        ch.getTarget(),
                        status,
                        detail,
                        now
                ));
            });
        }
    }

    private int severityRank(IncidentSeverity severity) {
        return switch (severity) {
            case CRITICAL -> 4;
            case HIGH -> 3;
            case MEDIUM -> 2;
            case LOW -> 1;
        };
    }

    private NotificationChannelView toView(NotificationChannelEntity ch) {
        return new NotificationChannelView(
                ch.getId(),
                ch.getName(),
                ch.getChannelType(),
                ch.getTarget(),
                ch.getMinSeverity(),
                ch.isEnabled(),
                ch.getCreatedAt()
        );
    }
}
