package com.liveops.modules.audit;

import com.liveops.modules.audit.AuditService.AuditLogView;
import com.liveops.security.LiveOpsPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit-logs")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public Page<AuditLogView> list(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return auditService.list(principal.tenantId(), action, page, size);
    }
}
