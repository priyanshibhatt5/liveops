package com.liveops.service;

import com.liveops.domain.EscalationPolicy;
import com.liveops.domain.User;
import com.liveops.repository.EscalationPolicyRepository;
import com.liveops.repository.NotificationLogRepository;
import com.liveops.repository.UserRepository;
import com.liveops.web.dto.OperationsDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class EscalationPolicyService {

    private final EscalationPolicyRepository policyRepository;
    private final UserRepository userRepository;
    private final NotificationLogRepository notificationRepository;

    public EscalationPolicyService(
            EscalationPolicyRepository policyRepository,
            UserRepository userRepository,
            NotificationLogRepository notificationRepository
    ) {
        this.policyRepository = policyRepository;
        this.userRepository = userRepository;
        this.notificationRepository = notificationRepository;
    }

    @Transactional
    public EscalationPolicyView create(UUID tenantId, CreateEscalationPolicyRequest request) {
        if (request.escalateToUserId() != null) {
            userRepository.findByIdAndTenantId(request.escalateToUserId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Escalation target user not found in organization"));
        }
        String webhook = request.webhookUrl() != null && !request.webhookUrl().isBlank()
                ? request.webhookUrl().trim()
                : null;

        EscalationPolicy policy = new EscalationPolicy(
                UUID.randomUUID(),
                tenantId,
                request.name().trim(),
                request.ackTimeoutMinutes(),
                request.resolveSlaMinutes(),
                request.escalateToUserId(),
                webhook,
                Instant.now()
        );
        policyRepository.save(policy);
        return toView(policy);
    }

    @Transactional(readOnly = true)
    public List<EscalationPolicyView> list(UUID tenantId) {
        return policyRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public EscalationPolicyView toggle(UUID tenantId, UUID policyId, boolean enabled) {
        EscalationPolicy policy = policyRepository.findByIdAndTenantId(policyId, tenantId)
                .orElseThrow(() -> new NotFoundException("Escalation policy not found"));
        policy.setEnabled(enabled);
        policyRepository.save(policy);
        return toView(policy);
    }

    @Transactional(readOnly = true)
    public List<NotificationLogView> listNotifications(UUID tenantId) {
        return notificationRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(n -> new NotificationLogView(
                        n.getId(),
                        n.getIncidentId(),
                        n.getChannel(),
                        n.getTarget(),
                        n.getStatus(),
                        n.getDetail(),
                        n.getCreatedAt()
                ))
                .toList();
    }

    private EscalationPolicyView toView(EscalationPolicy policy) {
        String targetName = policy.getEscalateToUserId() == null ? null :
                userRepository.findById(policy.getEscalateToUserId()).map(User::getFullName).orElse(null);
        return new EscalationPolicyView(
                policy.getId(),
                policy.getName(),
                policy.getAckTimeoutMinutes(),
                policy.getResolveSlaMinutes(),
                policy.getEscalateToUserId(),
                targetName,
                policy.getWebhookUrl(),
                policy.isEnabled(),
                policy.getCreatedAt()
        );
    }
}
