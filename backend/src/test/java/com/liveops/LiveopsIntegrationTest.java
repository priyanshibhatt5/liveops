package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import com.liveops.domain.Role;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:liveops_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class LiveopsIntegrationTest {

    @LocalServerPort
    private int port;

    private RestClient client() {
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @Test
    void multiTenantIsolationDeduplicationRbacAndLifecycleWorkEndToEnd() {
        RestClient http = client();

        // 1. Register Tenant A and Tenant B
        AuthResponse tenantAAdmin = http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Acme Cloud", "Alice Admin", "alice@acme.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(tenantAAdmin);
        assertEquals(Role.ORGANIZATION_OWNER, tenantAAdmin.user().role());

        AuthResponse tenantBAdmin = http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Beta Labs", "Bob Admin", "bob@beta.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(tenantBAdmin);
        assertNotEquals(tenantAAdmin.user().tenantId(), tenantBAdmin.user().tenantId());

        // 2. Tenant A creates a VIEWER member and verifies RBAC blocks mutation
        UserView viewerUser = http.post().uri("/api/auth/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Victor Viewer", "viewer@acme.io", "Password123!", Role.VIEWER))
                .retrieve()
                .body(UserView.class);
        assertNotNull(viewerUser);

        AuthResponse viewerAuth = http.post().uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("viewer@acme.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(viewerAuth);

        HttpClientErrorException forbiddenEx = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/services")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerAuth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new CreateServiceRequest("Payments API", "https://example.com/health", 30, 2))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, forbiddenEx.getStatusCode());

        // 3. Tenant A admin creates a monitored service
        ServiceView service = http.post().uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest("Payments API", "https://example.com/health", 30, 2))
                .retrieve()
                .body(ServiceView.class);
        assertNotNull(service);
        assertTrue(service.serviceKey().startsWith("svc_"));

        // 4. Unauthenticated, invalid API key, cross-tenant & VIEWER calls on /api/webhooks/alerts/{serviceKey} are rejected
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(HttpClientErrorException.class, () ->
                http.post()
                        .uri("/api/webhooks/alerts/" + service.serviceKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new WebhookAlertRequest("Unauth probe", "Should fail", IncidentSeverity.HIGH, "unauth-fp"))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(HttpClientErrorException.class, () ->
                http.post()
                        .uri("/api/webhooks/alerts/" + service.serviceKey())
                        .header("X-LiveOps-Key", "lo_live_invalid_secret_key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new WebhookAlertRequest("Bad key probe", "Should fail", IncidentSeverity.HIGH, "badkey-fp"))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.post()
                        .uri("/api/webhooks/alerts/" + service.serviceKey())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantBAdmin.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new WebhookAlertRequest("Cross-tenant probe", "Should fail", IncidentSeverity.HIGH, "idor-fp"))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.post()
                        .uri("/api/webhooks/alerts/" + service.serviceKey())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerAuth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new WebhookAlertRequest("Viewer probe", "Should fail", IncidentSeverity.HIGH, "viewer-fp"))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        // 5. Authenticated Tenant A owner fires 2 identical webhook alerts -> deduplicate into 1 incident with alertCount = 2
        ResponseEntity<IncidentView> firstWebhook = http.post()
                .uri("/api/webhooks/alerts/" + service.serviceKey())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new WebhookAlertRequest("High 5xx rate", "Checkout returning 503", IncidentSeverity.CRITICAL, "checkout-503"))
                .retrieve()
                .toEntity(IncidentView.class);
        assertEquals(HttpStatus.ACCEPTED, firstWebhook.getStatusCode());
        assertNotNull(firstWebhook.getBody());
        UUID incidentId = firstWebhook.getBody().id();
        assertEquals(1, firstWebhook.getBody().alertCount());

        IncidentView secondWebhook = http.post()
                .uri("/api/webhooks/alerts/" + service.serviceKey())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new WebhookAlertRequest("High 5xx rate", "Still failing", IncidentSeverity.CRITICAL, "checkout-503"))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(secondWebhook);
        assertEquals(incidentId, secondWebhook.id());
        assertEquals(2, secondWebhook.alertCount());

        // 5. Tenant B cannot read Tenant A's incident
        HttpClientErrorException notFoundForTenantB = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/incidents/" + incidentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantBAdmin.token())
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, notFoundForTenantB.getStatusCode());

        // 6. Acknowledge, chat, and resolve incident in Tenant A
        IncidentView acked = http.post().uri("/api/incidents/" + incidentId + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(acked);
        assertEquals(IncidentStatus.ACKNOWLEDGED, acked.status());

        IncidentEventView chat = http.post().uri("/api/incidents/" + incidentId + "/chat")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ChatMessageRequest("Rolling back payment-gateway v4.2"))
                .retrieve()
                .body(IncidentEventView.class);
        assertNotNull(chat);

        IncidentView resolved = http.post().uri("/api/incidents/" + incidentId + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(resolved);
        assertEquals(IncidentStatus.RESOLVED, resolved.status());

        List<IncidentEventView> timeline = http.get().uri("/api/incidents/" + incidentId + "/events")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAAdmin.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(timeline);
        assertEquals(5, timeline.size());
    }
}
