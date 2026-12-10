package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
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

    @Test
    void flywayMigrationsAndIncidentPersistenceWorkOnRealPostgres() {
        AuthResponse auth = authService.register(new RegisterRequest(
                "Postgres Org", "PG Admin", "pg@org.io", "Password123!"
        ));
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                auth.user().id(), auth.user().tenantId(), auth.user().email(), auth.user().fullName(), Role.ADMIN
        );

        IncidentView created = incidentService.createManualIncident(principal, new CreateIncidentRequest(
                null, "Database failover test", "Verified on real PostgreSQL 16", IncidentSeverity.HIGH, "pg-test"
        ));
        assertNotNull(created.id());
        assertEquals(1, created.alertCount());
    }
}
