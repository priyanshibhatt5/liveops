package com.liveops;

import com.liveops.domain.*;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.OutboxEventRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.*;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.OperationsDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:liveops_outbox_sla;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class OutboxAndSlaTest {

    @Autowired private AuthService authService;
    @Autowired private MonitoredServiceService serviceManager;
    @Autowired private IncidentService incidentService;
    @Autowired private EscalationPolicyService policyService;
    @Autowired private OutboxService outboxService;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private IncidentRepository incidentRepository;
    @Autowired private SlaEscalationScheduler slaScheduler;
    @Autowired private AnalyticsService analyticsService;
    @Autowired private ServiceDependencyService dependencyService;

    @Test
    void transactionalOutboxEscalationSlaAnalyticsAndDependenciesWork() {
        AuthResponse auth = authService.register(new RegisterRequest(
                "CloudScale", "Priya Admin", "priya@cloudscale.dev", "Password123!"
        ));
        LiveOpsPrincipal principal = new LiveOpsPrincipal(
                auth.user().id(), auth.user().tenantId(), auth.user().email(), auth.user().fullName(), Role.ADMIN
        );

        UserView onCall = authService.createMember(principal, new CreateMemberRequest(
                "OnCall Engineer", "oncall@cloudscale.dev", "Password123!", Role.ENGINEER
        ));

        EscalationPolicyView policy = policyService.create(principal.tenantId(), new CreateEscalationPolicyRequest(
                "Primary P1 Policy", 5, 30, onCall.id(), null
        ));
        assertTrue(policy.enabled());

        // Create dependency graph: WebApp -> ApiGateway -> AuthDB
        ServiceView authDb = serviceManager.createService(
                principal.tenantId(), new CreateServiceRequest("AuthDB", "https://example.com/db", 30, 2)
        );
        ServiceView apiGw = serviceManager.createService(
                principal.tenantId(), new CreateServiceRequest("ApiGateway", "https://example.com/gw", 30, 2)
        );
        ServiceView webApp = serviceManager.createService(
                principal.tenantId(), new CreateServiceRequest("WebApp", "https://example.com/web", 30, 2)
        );

        dependencyService.addDependency(principal.tenantId(), new CreateDependencyRequest(apiGw.id(), authDb.id()));
        dependencyService.addDependency(principal.tenantId(), new CreateDependencyRequest(webApp.id(), apiGw.id()));

        // Cycle check: AuthDB -> WebApp must fail
        assertThrows(BadRequestException.class, () ->
                dependencyService.addDependency(principal.tenantId(), new CreateDependencyRequest(authDb.id(), webApp.id()))
        );

        BlastRadiusView radius = dependencyService.computeBlastRadius(principal.tenantId(), authDb.id());
        assertEquals(2, radius.impactedServices().size());

        // Create incident -> verify Outbox event is written transactionally as PENDING
        IncidentView inc = incidentService.createManualIncident(principal, new CreateIncidentRequest(
                authDb.id(), "AuthDB connection pool exhausted", "100% connections busy", IncidentSeverity.CRITICAL, "authdb-pool"
        ));
        assertNotNull(inc.ackDueAt());
        assertNotNull(inc.resolveDueAt());
        assertEquals(1, outboxRepository.countByTenantIdAndStatus(principal.tenantId(), OutboxStatus.PENDING));

        // Relay outbox -> transitions to PUBLISHED
        int relayed = outboxService.relayPending();
        assertEquals(1, relayed);
        assertEquals(1, outboxRepository.countByTenantIdAndStatus(principal.tenantId(), OutboxStatus.PUBLISHED));

        // Simulate overdue ACK & SLA deadline -> verify scheduler escalates & marks SLA breached
        Incident entity = incidentRepository.findById(inc.id()).orElseThrow();
        entity.setSlaDeadlines(Instant.now().minusSeconds(120), Instant.now().minusSeconds(60));
        incidentRepository.save(entity);

        slaScheduler.evaluateNow();

        IncidentView escalated = incidentService.getIncident(principal.tenantId(), inc.id());
        assertTrue(escalated.escalated());
        assertTrue(escalated.slaBreached());
        assertEquals(onCall.id(), escalated.assignedToId());

        // Relay escalation + SLA breach outbox events
        assertEquals(2, outboxService.relayPending());

        // Resolve and check analytics
        incidentService.resolve(principal, inc.id());
        AnalyticsView analytics = analyticsService.getTenantAnalytics(principal.tenantId());
        assertEquals(1, analytics.totalIncidents());
        assertEquals(1, analytics.resolvedIncidents());
        assertEquals(1, analytics.slaBreachedIncidents());
        assertEquals(0.0, analytics.slaCompliancePercent());
        assertTrue(analytics.outboxPublishedCount() >= 3);

        // Flush Tenant A's RESOLVED outbox event first before testing cross-tenant relay isolation
        assertEquals(1, outboxService.relayPendingForTenant(principal.tenantId()));

        // Tenant-scoped manual relay must not relay another tenant's pending outbox rows
        AuthResponse tenantB = authService.register(new RegisterRequest(
                "IsolatedTenant", "Bob", "bob@isolated.dev", "Password123!"
        ));
        LiveOpsPrincipal principalB = new LiveOpsPrincipal(
                tenantB.user().id(), tenantB.user().tenantId(), tenantB.user().email(), tenantB.user().fullName(), Role.ADMIN
        );
        incidentService.createManualIncident(principalB, new CreateIncidentRequest(
                null, "Tenant B Incident", "Outbox isolation check", IncidentSeverity.HIGH, "tenant-b-outbox"
        ));
        assertEquals(1, outboxRepository.countByTenantIdAndStatus(principalB.tenantId(), OutboxStatus.PENDING));
        assertEquals(0, outboxService.relayPendingForTenant(principal.tenantId()));
        assertEquals(1, outboxRepository.countByTenantIdAndStatus(principalB.tenantId(), OutboxStatus.PENDING));
        assertEquals(1, outboxService.relayPendingForTenant(principalB.tenantId()));
    }
}
