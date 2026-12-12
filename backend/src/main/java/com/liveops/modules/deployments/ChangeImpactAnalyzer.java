package com.liveops.modules.deployments;

import com.liveops.domain.MonitoredService;
import com.liveops.domain.ServiceDependency;
import com.liveops.modules.deployments.DeploymentDtos.ConfigChangeFinding;
import com.liveops.repository.ServiceDependencyRepository;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Inspects changed file paths, configuration filenames/keywords, and tenant service topology
 * to determine affected services and reliability-sensitive configuration changes.
 */
@Component
public class ChangeImpactAnalyzer {

    private static final List<String> CONFIG_EXTENSIONS = List.of(
            ".yml", ".yaml", ".properties", ".toml", ".env", ".json", ".ini", ".conf", ".sql"
    );

    private static final Map<String, String> RELIABILITY_KEYWORDS = Map.ofEntries(
            Map.entry("retry", "RETRY_POLICY"),
            Map.entry("backoff", "RETRY_POLICY"),
            Map.entry("timeout", "TIMEOUT_CONFIG"),
            Map.entry("pool", "CONNECTION_POOL"),
            Map.entry("hikari", "CONNECTION_POOL"),
            Map.entry("connection", "CONNECTION_POOL"),
            Map.entry("db", "DATABASE_CONFIG"),
            Map.entry("database", "DATABASE_CONFIG"),
            Map.entry("migration", "SCHEMA_MIGRATION"),
            Map.entry("payment", "PAYMENT_WORKFLOW"),
            Map.entry("queue", "QUEUE_WORKER"),
            Map.entry("worker", "QUEUE_WORKER"),
            Map.entry("circuit", "CIRCUIT_BREAKER"),
            Map.entry("concurrency", "CONCURRENCY_LIMIT"),
            Map.entry("rate", "RATE_LIMIT")
    );

    private final ServiceDependencyRepository dependencyRepository;

    public ChangeImpactAnalyzer(ServiceDependencyRepository dependencyRepository) {
        this.dependencyRepository = dependencyRepository;
    }

    public record ChangeImpactResult(
            List<String> changedFiles,
            List<String> changedComponents,
            List<UUID> impactedServiceIds,
            List<ConfigChangeFinding> configChanges,
            Set<String> domainTokens
    ) {}

    public ChangeImpactResult analyze(
            UUID tenantId,
            MonitoredService primaryService,
            List<MonitoredService> tenantServices,
            List<String> rawChangedFiles,
            String contextText
    ) {
        List<String> files = rawChangedFiles != null
                ? rawChangedFiles.stream().filter(f -> f != null && !f.isBlank()).map(String::trim).distinct().toList()
                : List.of();

        List<ConfigChangeFinding> configChanges = new ArrayList<>();
        Set<String> domainTokens = new LinkedHashSet<>();

        if (contextText != null) {
            extractTokens(contextText, domainTokens);
        }

        for (String file : files) {
            String lower = file.toLowerCase(Locale.ROOT);
            extractTokens(lower, domainTokens);

            boolean isConfigFile = CONFIG_EXTENSIONS.stream().anyMatch(lower::endsWith)
                    || lower.contains("/config")
                    || lower.contains("helm/")
                    || lower.contains("k8s/")
                    || lower.contains("terraform/")
                    || lower.endsWith("dockerfile");

            List<String> matchedCategories = new ArrayList<>();
            for (var entry : RELIABILITY_KEYWORDS.entrySet()) {
                if (lower.contains(entry.getKey())) {
                    matchedCategories.add(entry.getValue());
                }
            }

            if (isConfigFile || !matchedCategories.isEmpty()) {
                String primaryCat = !matchedCategories.isEmpty() ? matchedCategories.get(0) : "GENERAL_CONFIG";
                String riskSignal = !matchedCategories.isEmpty() ? "HIGH" : "MEDIUM";
                String detail = !matchedCategories.isEmpty()
                        ? "Modifies reliability-sensitive path matching: " + String.join(", ", matchedCategories.stream().distinct().toList())
                        : "Modifies configuration or infrastructure manifest";
                configChanges.add(new ConfigChangeFinding(file, primaryCat, riskSignal, detail));
            }
        }

        // Map impacted services from primaryService + path matching + dependency edges
        LinkedHashMap<UUID, String> impacted = new LinkedHashMap<>();
        if (primaryService != null) {
            impacted.put(primaryService.getId(), primaryService.getName());
        }

        String searchBlob = (String.join(" ", files) + " " + (contextText != null ? contextText : "")).toLowerCase(Locale.ROOT);
        for (MonitoredService svc : tenantServices) {
            String nameLower = svc.getName().toLowerCase(Locale.ROOT);
            String keyLower = svc.getServiceKey().toLowerCase(Locale.ROOT);
            String baseToken = nameLower.replace("-service", "").replace("_service", "");
            if (searchBlob.contains(nameLower)
                    || searchBlob.contains(keyLower)
                    || (baseToken.length() >= 3 && searchBlob.contains(baseToken))) {
                impacted.put(svc.getId(), svc.getName());
            }
        }

        // Include direct upstream/downstream dependency links for blast-radius awareness
        if (!impacted.isEmpty()) {
            List<ServiceDependency> deps = dependencyRepository.findByTenantId(tenantId);
            Map<UUID, MonitoredService> byId = new HashMap<>();
            tenantServices.forEach(s -> byId.put(s.getId(), s));

            List<UUID> initialIds = new ArrayList<>(impacted.keySet());
            for (ServiceDependency d : deps) {
                if (initialIds.contains(d.getSourceServiceId()) && byId.containsKey(d.getDependsOnServiceId())) {
                    MonitoredService dep = byId.get(d.getDependsOnServiceId());
                    impacted.putIfAbsent(dep.getId(), dep.getName() + " (dependency)");
                }
            }
        }

        return new ChangeImpactResult(
                files,
                new ArrayList<>(impacted.values()),
                new ArrayList<>(impacted.keySet()),
                configChanges,
                domainTokens
        );
    }

    private static void extractTokens(String text, Set<String> target) {
        if (text == null) return;
        for (String tok : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (tok.length() >= 3) {
                target.add(tok);
            }
        }
    }
}
