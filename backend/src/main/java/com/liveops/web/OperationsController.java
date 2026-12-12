package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.AnalyticsService;
import com.liveops.service.EscalationPolicyService;
import com.liveops.service.NotificationDispatchService;
import com.liveops.service.OutboxService;
import com.liveops.service.PresenceService;
import com.liveops.web.dto.OperationsDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class OperationsController {

    private final AnalyticsService analyticsService;
    private final EscalationPolicyService policyService;
    private final OutboxService outboxService;
    private final PresenceService presenceService;
    private final NotificationDispatchService notificationDispatchService;

    public OperationsController(
            AnalyticsService analyticsService,
            EscalationPolicyService policyService,
            OutboxService outboxService,
            PresenceService presenceService,
            NotificationDispatchService notificationDispatchService
    ) {
        this.analyticsService = analyticsService;
        this.policyService = policyService;
        this.outboxService = outboxService;
        this.presenceService = presenceService;
        this.notificationDispatchService = notificationDispatchService;
    }

    @GetMapping("/analytics")
    public AnalyticsView analytics(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return analyticsService.getTenantAnalytics(principal.tenantId());
    }

    @GetMapping("/escalation-policies")
    public List<EscalationPolicyView> listPolicies(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return policyService.list(principal.tenantId());
    }

    @PostMapping("/escalation-policies")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public EscalationPolicyView createPolicy(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateEscalationPolicyRequest request
    ) {
        return policyService.create(principal.tenantId(), request);
    }

    @PatchMapping("/escalation-policies/{policyId}/toggle")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public EscalationPolicyView togglePolicy(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID policyId,
            @RequestParam boolean enabled
    ) {
        return policyService.toggle(principal.tenantId(), policyId, enabled);
    }

    @GetMapping("/outbox")
    public List<OutboxEventView> outbox(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return outboxService.listRecent(principal.tenantId());
    }

    @PostMapping("/outbox/relay")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public java.util.Map<String, Integer> relayNow(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return java.util.Map.of("published", outboxService.relayPendingForTenant(principal.tenantId()));
    }

    @GetMapping("/outbox/dead-letters")
    public List<DeadLetterEventView> deadLetters(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return outboxService.listDeadLetters(principal.tenantId());
    }

    @PostMapping("/outbox/dead-letters/{dlqId}/replay")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public DeadLetterEventView replayDeadLetter(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID dlqId
    ) {
        return outboxService.replayDeadLetter(principal.tenantId(), dlqId);
    }

    @GetMapping("/notifications")
    public List<NotificationLogView> notifications(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return policyService.listNotifications(principal.tenantId());
    }

    @GetMapping("/notification-channels")
    public List<NotificationChannelView> listChannels(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return notificationDispatchService.listChannels(principal.tenantId());
    }

    @PostMapping("/notification-channels")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public NotificationChannelView createChannel(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateNotificationChannelRequest request
    ) {
        return notificationDispatchService.createChannel(principal.tenantId(), request);
    }

    @PatchMapping("/notification-channels/{channelId}/toggle")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public NotificationChannelView toggleChannel(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID channelId,
            @RequestParam boolean enabled
    ) {
        return notificationDispatchService.toggleChannel(principal.tenantId(), channelId, enabled);
    }

    @PostMapping("/presence/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void heartbeat(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        presenceService.heartbeat(principal);
    }

    @GetMapping("/presence")
    public List<OnlineResponderView> presence(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return presenceService.listOnline(principal.tenantId());
    }
}
