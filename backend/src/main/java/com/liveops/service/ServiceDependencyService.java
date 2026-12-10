package com.liveops.service;

import com.liveops.domain.MonitoredService;
import com.liveops.domain.ServiceDependency;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.repository.ServiceDependencyRepository;
import com.liveops.web.dto.OperationsDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class ServiceDependencyService {

    private final ServiceDependencyRepository dependencyRepository;
    private final MonitoredServiceRepository serviceRepository;

    public ServiceDependencyService(
            ServiceDependencyRepository dependencyRepository,
            MonitoredServiceRepository serviceRepository
    ) {
        this.dependencyRepository = dependencyRepository;
        this.serviceRepository = serviceRepository;
    }

    @Transactional
    public ServiceDependencyView addDependency(UUID tenantId, CreateDependencyRequest request) {
        if (request.sourceServiceId().equals(request.dependsOnServiceId())) {
            throw new BadRequestException("A service cannot depend on itself");
        }
        MonitoredService source = serviceRepository.findByIdAndTenantId(request.sourceServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Source service not found"));
        MonitoredService target = serviceRepository.findByIdAndTenantId(request.dependsOnServiceId(), tenantId)
                .orElseThrow(() -> new NotFoundException("Target dependency service not found"));

        if (dependencyRepository.existsBySourceServiceIdAndDependsOnServiceId(source.getId(), target.getId())) {
            throw new ConflictException("Dependency already exists");
        }

        // Cycle check: if target can reach source, adding source -> target creates a cycle
        if (reaches(tenantId, target.getId(), source.getId())) {
            throw new BadRequestException("Adding this dependency would introduce a cycle");
        }

        ServiceDependency dep = new ServiceDependency(
                UUID.randomUUID(),
                tenantId,
                source.getId(),
                target.getId(),
                Instant.now()
        );
        dependencyRepository.save(dep);
        return new ServiceDependencyView(
                dep.getId(),
                source.getId(),
                source.getName(),
                target.getId(),
                target.getName(),
                dep.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<ServiceDependencyView> listDependencies(UUID tenantId) {
        Map<UUID, String> names = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> names.put(s.getId(), s.getName()));

        return dependencyRepository.findByTenantId(tenantId)
                .stream()
                .map(d -> new ServiceDependencyView(
                        d.getId(),
                        d.getSourceServiceId(),
                        names.getOrDefault(d.getSourceServiceId(), "Unknown"),
                        d.getDependsOnServiceId(),
                        names.getOrDefault(d.getDependsOnServiceId(), "Unknown"),
                        d.getCreatedAt()
                ))
                .toList();
    }

    @Transactional
    public void removeDependency(UUID tenantId, UUID dependencyId) {
        ServiceDependency dep = dependencyRepository.findByIdAndTenantId(dependencyId, tenantId)
                .orElseThrow(() -> new NotFoundException("Dependency not found"));
        dependencyRepository.delete(dep);
    }

    @Transactional(readOnly = true)
    public BlastRadiusView computeBlastRadius(UUID tenantId, UUID failedServiceId) {
        MonitoredService root = serviceRepository.findByIdAndTenantId(failedServiceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));

        Map<UUID, MonitoredService> servicesById = new HashMap<>();
        serviceRepository.findByTenantIdOrderByCreatedAtDesc(tenantId)
                .forEach(s -> servicesById.put(s.getId(), s));

        // Reverse graph: dependsOn -> list of dependent services impacted when dependsOn fails
        Map<UUID, List<UUID>> reverseEdges = new HashMap<>();
        for (ServiceDependency dep : dependencyRepository.findByTenantId(tenantId)) {
            reverseEdges
                    .computeIfAbsent(dep.getDependsOnServiceId(), ignored -> new ArrayList<>())
                    .add(dep.getSourceServiceId());
        }

        Set<UUID> visited = new HashSet<>();
        Queue<UUID> queue = new ArrayDeque<>();
        visited.add(failedServiceId);
        queue.add(failedServiceId);

        List<ImpactedServiceView> impacted = new ArrayList<>();
        while (!queue.isEmpty()) {
            UUID current = queue.poll();
            for (UUID dependentId : reverseEdges.getOrDefault(current, List.of())) {
                if (visited.add(dependentId)) {
                    queue.add(dependentId);
                    MonitoredService svc = servicesById.get(dependentId);
                    if (svc != null) {
                        impacted.add(new ImpactedServiceView(
                                svc.getId(),
                                svc.getName(),
                                svc.getCurrentStatus().name()
                        ));
                    }
                }
            }
        }

        return new BlastRadiusView(root.getId(), root.getName(), impacted);
    }

    private boolean reaches(UUID tenantId, UUID start, UUID target) {
        Map<UUID, List<UUID>> edges = new HashMap<>();
        for (ServiceDependency dep : dependencyRepository.findByTenantId(tenantId)) {
            edges.computeIfAbsent(dep.getSourceServiceId(), ignored -> new ArrayList<>())
                    .add(dep.getDependsOnServiceId());
        }
        Set<UUID> visited = new HashSet<>();
        Queue<UUID> q = new ArrayDeque<>();
        q.add(start);
        visited.add(start);
        while (!q.isEmpty()) {
            UUID curr = q.poll();
            if (curr.equals(target)) return true;
            for (UUID next : edges.getOrDefault(curr, List.of())) {
                if (visited.add(next)) q.add(next);
            }
        }
        return false;
    }
}
