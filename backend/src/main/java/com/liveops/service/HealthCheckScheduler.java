package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.MonitoredService;
import com.liveops.repository.MonitoredServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;

@Component
public class HealthCheckScheduler {

    private static final Logger log = LoggerFactory.getLogger(HealthCheckScheduler.class);

    private final MonitoredServiceRepository serviceRepository;
    private final MonitoredServiceService monitoredServiceService;
    private final AppProperties properties;

    public HealthCheckScheduler(
            MonitoredServiceRepository serviceRepository,
            MonitoredServiceService monitoredServiceService,
            AppProperties properties
    ) {
        this.serviceRepository = serviceRepository;
        this.monitoredServiceService = monitoredServiceService;
        this.properties = properties;
    }

    @Scheduled(fixedDelay = 5000)
    public void runDueHealthChecks() {
        if (!properties.healthCheckEnabled()) {
            return;
        }

        Instant now = Instant.now();
        List<MonitoredService> dueServices = serviceRepository.findByEnabledTrue()
                .stream()
                .filter(s -> s.getLastCheckedAt() == null
                        || !s.getLastCheckedAt().plusSeconds(s.getCheckIntervalSeconds()).isAfter(now))
                .toList();

        if (dueServices.isEmpty()) {
            return;
        }

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (MonitoredService service : dueServices) {
                executor.submit(() -> {
                    try {
                        monitoredServiceService.executeProbe(service.getId());
                    } catch (Exception ex) {
                        log.warn("Health probe failed for service {}: {}", service.getId(), ex.getMessage());
                    }
                });
            }
        }
    }
}
