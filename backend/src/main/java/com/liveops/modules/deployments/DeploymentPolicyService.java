package com.liveops.modules.deployments;

import com.liveops.domain.MonitoredService;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.deployments.DeploymentDtos.DeploymentPolicyRequest;
import com.liveops.modules.deployments.DeploymentDtos.DeploymentPolicyView;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class DeploymentPolicyService {

    private final DeploymentPolicyRepository policyRepository;
    private final MonitoredServiceRepository serviceRepository;
    private final AuditService auditService;

    public DeploymentPolicyService(
            DeploymentPolicyRepository policyRepository,
            MonitoredServiceRepository serviceRepository,
            AuditService auditService
    ) {
        this.policyRepository = policyRepository;
        this.serviceRepository = serviceRepository;
        this.auditService = auditService;
    }

    @Transactional
    public DeploymentPolicyView upsertPolicy(LiveOpsPrincipal principal, DeploymentPolicyRequest req) {
        UUID tenantId = principal.tenantId();
        if (req.warnRiskThreshold() >= req.blockRiskThreshold()) {
            throw new BadRequestException("warnRiskThreshold must be strictly less than blockRiskThreshold");
        }

        String serviceName = null;
        if (req.serviceId() != null) {
            MonitoredService svc = serviceRepository.findByIdAndTenantId(req.serviceId(), tenantId)
                    .orElseThrow(() -> new NotFoundException("Target monitored service not found"));
            serviceName = svc.getName();
        }

        Instant now = Instant.now();
        Optional<DeploymentPolicy> existingOpt = req.serviceId() != null
                ? policyRepository.findFirstByTenantIdAndServiceIdAndEnabledTrueOrderByUpdatedAtDesc(tenantId, req.serviceId())
                : policyRepository.findFirstByTenantIdAndServiceIdIsNullAndEnabledTrueOrderByUpdatedAtDesc(tenantId);

        DeploymentPolicy saved;
        if (existingOpt.isPresent()) {
            DeploymentPolicy existing = existingOpt.get();
            existing.updatePolicy(
                    req.name().trim(),
                    req.warnRiskThreshold(),
                    req.blockRiskThreshold(),
                    req.requireRegressionExecution(),
                    req.blockOnFailedExperiment(),
                    req.warnOnMissingHistory(),
                    req.warnOnIncompleteGithubPerms(),
                    req.autoExecuteVerifiedScenarios(),
                    req.maxExperimentsPerRelease(),
                    req.enabled(),
                    principal.userId(),
                    now
            );
            saved = policyRepository.save(existing);
        } else {
            saved = policyRepository.save(new DeploymentPolicy(
                    UUID.randomUUID(),
                    tenantId,
                    req.serviceId(),
                    req.name().trim(),
                    req.warnRiskThreshold(),
                    req.blockRiskThreshold(),
                    req.requireRegressionExecution(),
                    req.blockOnFailedExperiment(),
                    req.warnOnMissingHistory(),
                    req.warnOnIncompleteGithubPerms(),
                    req.autoExecuteVerifiedScenarios(),
                    req.maxExperimentsPerRelease(),
                    req.enabled(),
                    principal.userId(),
                    now
            ));
        }

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "DEPLOYMENT_POLICY_UPDATED",
                "DEPLOYMENT_POLICY",
                saved.getId().toString(),
                "name=" + saved.getName() + ", warn=" + saved.getWarnRiskThreshold() + ", block=" + saved.getBlockRiskThreshold()
        );
        return toView(saved, serviceName);
    }

    @Transactional(readOnly = true)
    public List<DeploymentPolicyView> listPolicies(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> names.put(s.getId(), s.getName()));
        List<DeploymentPolicyView> list = policyRepository.findByTenantIdOrderByUpdatedAtDesc(tenantId).stream()
                .map(p -> toView(p, p.getServiceId() != null ? names.get(p.getServiceId()) : null))
                .toList();
        if (list.isEmpty()) {
            return List.of(defaultPolicyView(tenantId));
        }
        return list;
    }

    @Transactional(readOnly = true)
    public DeploymentPolicyView resolveEffectivePolicy(UUID tenantId, UUID serviceId) {
        if (serviceId != null) {
            Optional<DeploymentPolicy> svcPolicy =
                    policyRepository.findFirstByTenantIdAndServiceIdAndEnabledTrueOrderByUpdatedAtDesc(tenantId, serviceId);
            if (svcPolicy.isPresent()) {
                String svcName = serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                        .map(MonitoredService::getName).orElse(null);
                return toView(svcPolicy.get(), svcName);
            }
        }
        return policyRepository.findFirstByTenantIdAndServiceIdIsNullAndEnabledTrueOrderByUpdatedAtDesc(tenantId)
                .map(p -> toView(p, null))
                .orElseGet(() -> defaultPolicyView(tenantId));
    }

    public static DeploymentPolicyView defaultPolicyView(UUID tenantId) {
        Instant now = Instant.now();
        return new DeploymentPolicyView(
                null,
                tenantId,
                null,
                "Organization Default",
                "Default Failure-Aware Release Policy",
                35.0,
                70.0,
                true,
                true,
                true,
                true,
                true,
                3,
                true,
                now,
                now
        );
    }

    public DeploymentPolicyView toView(DeploymentPolicy p, String serviceName) {
        return new DeploymentPolicyView(
                p.getId(),
                p.getTenantId(),
                p.getServiceId(),
                serviceName != null ? serviceName : (p.getServiceId() == null ? "Organization Default" : "Service Policy"),
                p.getName(),
                p.getWarnRiskThreshold(),
                p.getBlockRiskThreshold(),
                p.isRequireRegressionExecution(),
                p.isBlockOnFailedExperiment(),
                p.isWarnOnMissingHistory(),
                p.isWarnOnIncompleteGithubPerms(),
                p.isAutoExecuteVerifiedScenarios(),
                p.getMaxExperimentsPerRelease(),
                p.isEnabled(),
                p.getCreatedAt(),
                p.getUpdatedAt()
        );
    }
}
