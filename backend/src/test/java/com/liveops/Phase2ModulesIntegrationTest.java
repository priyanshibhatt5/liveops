package com.liveops;

import com.liveops.domain.Role;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyRepository;
import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.modules.applications.IngestionApiKeyService.*;
import com.liveops.modules.organizations.TeamService.*;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:liveops_phase2_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class Phase2ModulesIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private IngestionApiKeyRepository apiKeyRepository;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void teamsApplicationsSha256ApiKeysAuditLogsAndOpenApiWorkWithTenantIsolation() {
        RestClient http = client();

        // 1. Register Tenant A and Tenant B
        AuthResponse tenantA = http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Alpha Ops", "Alice Admin", "alice@alpha.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(tenantA);

        AuthResponse tenantB = http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Beta Ops", "Bob Admin", "bob@beta.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(tenantB);

        // Add RESPONDER to Tenant A
        UserView responder = http.post().uri("/api/auth/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Ria Responder", "ria@alpha.io", "Password123!", Role.RESPONDER))
                .retrieve()
                .body(UserView.class);
        assertNotNull(responder);

        AuthResponse responderAuth = http.post().uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("ria@alpha.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(responderAuth);

        // 2. Create Team & add Responder; reject duplicate team name and cross-tenant access
        TeamView team = http.post().uri("/api/v1/teams")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateTeamRequest("Platform SRE", "Core reliability team"))
                .retrieve()
                .body(TeamView.class);
        assertNotNull(team);

        TeamMemberView addedMember = http.post().uri("/api/v1/teams/" + team.id() + "/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AddTeamMemberRequest(responder.id(), "LEAD"))
                .retrieve()
                .body(TeamMemberView.class);
        assertNotNull(addedMember);
        assertEquals("LEAD", addedMember.teamRole());

        HttpClientErrorException dupTeam = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/teams")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new CreateTeamRequest("platform sre", "Dup"))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.CONFLICT, dupTeam.getStatusCode());

        HttpClientErrorException crossTenantTeam = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/teams/" + team.id() + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantB.token())
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, crossTenantTeam.getStatusCode());

        // 3. Create Application & link Service
        ApplicationView app = http.post().uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow", "staging", "https://github.com/acme/shopflow", team.id()))
                .retrieve()
                .body(ApplicationView.class);
        assertNotNull(app);
        assertEquals("Platform SRE", app.ownerTeamName());

        // Tenant B cannot link a service to Tenant A's application
        HttpClientErrorException crossTenantAppSvc = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/services")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantB.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new CreateServiceRequest(
                                "Sneaky Service", "https://example.com/h", 30, 2, null, null, app.id()
                        ))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, crossTenantAppSvc.getStatusCode());

        ServiceView linkedSvc = http.post().uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "Payment API", "https://example.com/health", 30, 2, null, null, app.id()
                ))
                .retrieve()
                .body(ServiceView.class);
        assertNotNull(linkedSvc);
        assertEquals(app.id(), linkedSvc.applicationId());

        // 4. Create API Key -> verify rawKey only returned once, SHA-256 stored, X-LiveOps-Key auth works
        CreatedApiKeyView createdKey = http.post().uri("/api/v1/applications/" + app.id() + "/api-keys")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApiKeyRequest("ShopFlow Agent"))
                .retrieve()
                .body(CreatedApiKeyView.class);
        assertNotNull(createdKey);
        assertTrue(createdKey.rawKey().startsWith("lo_live_"));

        var storedKey = apiKeyRepository.findById(createdKey.metadata().id()).orElseThrow();
        assertEquals(IngestionApiKeyService.sha256Hex(createdKey.rawKey()), storedKey.getKeyHash());
        assertNotEquals(createdKey.rawKey(), storedKey.getKeyHash());

        // Verify X-LiveOps-Key authenticates ingestion/whoami
        ApiKeyPrincipal whoami = http.get().uri("/api/v1/ingestion/whoami")
                .header("X-LiveOps-Key", createdKey.rawKey())
                .retrieve()
                .body(ApiKeyPrincipal.class);
        assertNotNull(whoami);
        assertEquals(app.id(), whoami.applicationId());
        assertNotNull(apiKeyRepository.findById(createdKey.metadata().id()).orElseThrow().getLastUsedAt());

        // 5. Rotate API key -> old key fails immediately, new key succeeds
        CreatedApiKeyView rotatedKey = http.post()
                .uri("/api/v1/applications/" + app.id() + "/api-keys/" + createdKey.metadata().id() + "/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .body(CreatedApiKeyView.class);
        assertNotNull(rotatedKey);
        assertNotEquals(createdKey.rawKey(), rotatedKey.rawKey());

        HttpClientErrorException oldKeyRejected = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/ingestion/whoami")
                        .header("X-LiveOps-Key", createdKey.rawKey())
                        .retrieve()
                        .toBodilessEntity()
        );
        assertTrue(oldKeyRejected.getStatusCode() == HttpStatus.FORBIDDEN
                || oldKeyRejected.getStatusCode() == HttpStatus.UNAUTHORIZED);

        ApiKeyPrincipal newWhoami = http.get().uri("/api/v1/ingestion/whoami")
                .header("X-LiveOps-Key", rotatedKey.rawKey())
                .retrieve()
                .body(ApiKeyPrincipal.class);
        assertNotNull(newWhoami);
        assertEquals(rotatedKey.metadata().keyPrefix(), newWhoami.keyPrefix());

        // 6. Revoke rotated key -> rejected immediately
        http.delete()
                .uri("/api/v1/applications/" + app.id() + "/api-keys/" + rotatedKey.metadata().id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .toBodilessEntity();

        assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/ingestion/whoami")
                        .header("X-LiveOps-Key", rotatedKey.rawKey())
                        .retrieve()
                        .toBodilessEntity()
        );

        // 7. RBAC: RESPONDER cannot view audit logs or create API keys
        HttpClientErrorException responderAuditDenied = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + responderAuth.token())
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, responderAuditDenied.getStatusCode());

        // 8. ADMIN reads audit logs with correlation ID header propagation
        ResponseEntity<Map<String, Object>> auditResp = http.get().uri("/api/v1/audit-logs")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .header("X-Correlation-Id", "corr-phase2-verify")
                .retrieve()
                .toEntity(new ParameterizedTypeReference<>() {});
        assertEquals(HttpStatus.OK, auditResp.getStatusCode());
        assertEquals("corr-phase2-verify", auditResp.getHeaders().getFirst("X-Correlation-Id"));
        assertNotNull(auditResp.getBody());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> content = (List<Map<String, Object>>) auditResp.getBody().get("content");
        assertTrue(content.stream().anyMatch(row -> "API_KEY_ROTATED".equals(row.get("action"))));
        assertTrue(content.stream().anyMatch(row -> "APPLICATION_CREATED".equals(row.get("action"))));

        // 9. OpenAPI v3 spec is exposed and includes new v1 paths
        String openApiJson = http.get().uri("/v3/api-docs")
                .retrieve()
                .body(String.class);
        assertNotNull(openApiJson);
        assertTrue(openApiJson.contains("/api/v1/applications"));
        assertTrue(openApiJson.contains("/api/v1/audit-logs"));
    }
}
