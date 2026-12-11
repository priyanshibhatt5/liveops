package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.modules.applications.ApplicationService;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.organizations.TeamService;
import com.liveops.modules.organizations.TeamService.CreateTeamRequest;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.AuthService;
import com.liveops.service.IncidentService;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import com.liveops.web.dto.IncidentDtos.CreateIncidentRequest;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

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

    @Test
    void flywayMigrationsV1ThroughV4AndCoreModulesWorkOnRealPostgres() {
        AuthResponse auth = authService.register(new RegisterRequest(
                "Postgres Org", "PG Admin", "pg@org.io", "Password123!"
        ));
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                auth.user().id(), auth.user().tenantId(), auth.user().email(), auth.user().fullName(), Role.ADMIN
        );

        var team = teamService.createTeam(principal, new CreateTeamRequest("Core SRE", "Postgres verified"));
        var app = applicationService.create(principal, new CreateApplicationRequest(
                "ShopFlow", "staging", null, team.id()
        ));
        var key = apiKeyService.createKey(principal, app.id(), new CreateApiKeyRequest("PG Key"));
        assertTrue(apiKeyService.authenticateRawKey(key.rawKey()).isPresent());

        IncidentView created = incidentService.createManualIncident(principal, new CreateIncidentRequest(
                null, "Database failover test", "Verified on real PostgreSQL 16", IncidentSeverity.HIGH, "pg-test"
        ));
        assertNotNull(created.id());
        assertEquals(1, created.alertCount());
        assertFalse(auditService.list(principal.tenantId(), null, 0, 20).isEmpty());
    }
}
