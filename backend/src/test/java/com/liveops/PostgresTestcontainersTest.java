package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.modules.alerts.AlertDtos.AlertmanagerAlert;
import com.liveops.modules.alerts.AlertDtos.AlertmanagerWebhookRequest;
import com.liveops.modules.alerts.AlertIngestionService;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.applications.ApplicationService;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.organizations.TeamService;
import com.liveops.modules.organizations.TeamService.CreateTeamRequest;
import com.liveops.modules.telemetry.TelemetryDtos.BatchMetricRequest;
import com.liveops.modules.telemetry.TelemetryDtos.IngestLogRequest;
import com.liveops.modules.telemetry.TelemetryDtos.IngestMetricRequest;
import com.liveops.modules.telemetry.TelemetryService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.AuthService;
import com.liveops.service.IncidentService;
import com.liveops.service.MonitoredServiceService;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import com.liveops.web.dto.IncidentDtos.CreateIncidentRequest;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.ServiceDtos.CreateServiceRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.liveops.modules.deployments.DeploymentDtos.DeploymentPolicyRequest;
import com.liveops.modules.deployments.DeploymentPolicyService;
import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.RegressionDtos.CreateScenarioRequest;
import com.liveops.modules.experiments.RegressionScenarioService;
import com.liveops.service.RunbookService;
import com.liveops.web.dto.OperationsDtos.CreateRunbookRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class PostgresTestcontainersTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("liveops.health-check-enabled", () -> "false");
        registry.add("liveops.outbox-relay-enabled", () -> "false");
        registry.add("liveops.sla-scheduler-enabled", () -> "false");
    }

    @Autowired private AuthService authService;
    @Autowired private IncidentService incidentService;
    @Autowired private TeamService teamService;
    @Autowired private ApplicationService applicationService;
    @Autowired private IngestionApiKeyService apiKeyService;
    @Autowired private AuditService auditService;
    @Autowired private MonitoredServiceService monitoredServiceService;
    @Autowired private TelemetryService telemetryService;
    @Autowired private AlertIngestionService alertIngestionService;
    @Autowired private RegressionScenarioService regressionScenarioService;
    @Autowired private DeploymentPolicyService deploymentPolicyService;
    @Autowired private RunbookService runbookService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void flywayMigrationsV1ThroughV13AndCoreModulesWorkOnRealPostgres() {
        AuthResponse auth = authService.register(new RegisterRequest(
                "Postgres Org", "PG Admin", "pg@org.io", "Password123!"
        ));
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                auth.user().id(), auth.user().tenantId(), auth.user().email(), auth.user().fullName(), Role.ORGANIZATION_OWNER
        );

        var team = teamService.createTeam(principal, new CreateTeamRequest("Core SRE", "Postgres verified"));
        var app = applicationService.create(principal, new CreateApplicationRequest(
                "ShopFlow", "staging", null, team.id()
        ));
        var svc = monitoredServiceService.createService(principal.tenantId(), new CreateServiceRequest(
                "pg-payment", "http://localhost:8095/health", 30, 2, null, null, app.id()
        ));
        var key = apiKeyService.createKey(principal, app.id(), new CreateApiKeyRequest("PG Key"));
        ApiKeyPrincipal keyPrincipal = apiKeyService.authenticateRawKey(key.rawKey()).orElseThrow();

        var batchResult = telemetryService.ingestMetricBatch(keyPrincipal, new BatchMetricRequest(List.of(
                new IngestMetricRequest(svc.id(), "http.latency.p95", 38.4, "ms", Map.of("env", "staging"), Instant.now())
        )));
        assertEquals(1, batchResult.acceptedCount());

        var logSaved = telemetryService.ingestLog(keyPrincipal, new IngestLogRequest(
                svc.id(), "INFO", "PG telemetry probe OK", "tr-pg-1", null, Map.of("host", "pg"), Instant.now()
        ));
        assertNotNull(logSaved.id());

        var amPayload = new AlertmanagerWebhookRequest(
                "pg-receiver",
                "firing",
                List.of(new AlertmanagerAlert(
                        "firing",
                        Map.of("alertname", "PgPoolHigh", "severity", "critical"),
                        Map.of("summary", "Pool > 90%"),
                        "2026-12-11T10:00:00Z",
                        "0001-01-01T00:00:00Z",
                        null,
                        "pg-fp-1"
                )),
                Map.of(), Map.of(), Map.of(), null, "4", null, 0
        );
        assertEquals(1, alertIngestionService.ingestAlertmanagerWebhook(svc.serviceKey(), keyPrincipal, amPayload).processedAlerts());
        assertEquals(1, alertIngestionService.ingestAlertmanagerWebhook(svc.serviceKey(), keyPrincipal, amPayload).duplicateAlerts());

        IncidentView created = incidentService.createManualIncident(principal, new CreateIncidentRequest(
                null, "Database failover test", "Verified on real PostgreSQL 16", IncidentSeverity.HIGH, "pg-test"
        ));
        assertNotNull(created.id());
        assertEquals(1, created.alertCount());
        assertFalse(auditService.list(principal.tenantId(), null, 0, 20).isEmpty());

        Integer appliedMigrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true",
                Integer.class
        );
        assertNotNull(appliedMigrations);
        assertTrue(appliedMigrations >= 13, "Expected V1-V13 migrations on PostgreSQL 16");

        var scenario = regressionScenarioService.createScenario(principal, new CreateScenarioRequest(
                svc.id(),
                null,
                "PG Payment Timeout Scenario",
                "Timeout regression probe",
                ExperimentFailureType.PAYMENT_TIMEOUT,
                "STAGING",
                null,
                null,
                "Order returns 504 safely",
                "Health recovers to 200",
                null,
                30,
                "Reset simulated fault",
                null
        ));
        assertNotNull(scenario.id());

        var policy = deploymentPolicyService.upsertPolicy(principal, new DeploymentPolicyRequest(
                "PG Default Release Policy", null, 35.0, 70.0, true, true, true, true, true, 3, true
        ));
        assertNotNull(policy.id());

        var runbook = runbookService.create(principal.tenantId(), new CreateRunbookRequest(
                svc.id(),
                "PG Diagnostic Check",
                "1. Probe ShopFlow\n2. Confirm recovery",
                "DIAGNOSTIC_HEALTH_CHECK",
                null
        ));
        assertNotNull(runbook.id());
    }
}
