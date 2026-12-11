package com.liveops.modules.audit;

import com.liveops.modules.shared.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuditService {

    public record AuditLogView(
            UUID id,
            UUID actorId,
            String actorEmail,
            String action,
            String resourceType,
            String resourceId,
            String detail,
            String correlationId,
            Instant createdAt
    ) {}

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public void record(
            UUID tenantId,
            UUID actorId,
            String actorEmail,
            String action,
            String resourceType,
            String resourceId,
            String detail
    ) {
        String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
        auditLogRepository.save(new AuditLog(
                UUID.randomUUID(),
                tenantId,
                actorId,
                actorEmail != null ? actorEmail : "system",
                action,
                resourceType,
                resourceId,
                detail,
                corrId,
                Instant.now()
        ));
    }

    @Transactional(readOnly = true)
    public Page<AuditLogView> list(UUID tenantId, String action, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<AuditLog> result = (action != null && !action.isBlank())
                ? auditLogRepository.findByTenantIdAndActionOrderByCreatedAtDesc(tenantId, action.trim(), pageable)
                : auditLogRepository.findByTenantIdOrderByCreatedAtDesc(tenantId, pageable);
        return result.map(a -> new AuditLogView(
                a.getId(),
                a.getActorId(),
                a.getActorEmail(),
                a.getAction(),
                a.getResourceType(),
                a.getResourceId(),
                a.getDetail(),
                a.getCorrelationId(),
                a.getCreatedAt()
        ));
    }
}
