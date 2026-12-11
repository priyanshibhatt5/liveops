package com.liveops;

import com.liveops.domain.Role;
import com.liveops.modules.organizations.OrganizationMapper.OrganizationMemberView;
import com.liveops.modules.organizations.OrganizationMapper.OrganizationView;
import com.liveops.modules.organizations.OrganizationService.UpdateMemberRoleRequest;
import com.liveops.modules.organizations.OrganizationService.UpdateOrganizationRequest;
import com.liveops.security.JwtService;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.AuthDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:liveops_identity_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class IdentityAndOrganizationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JwtService jwtService;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void registrationRefreshLogoutExpiredJwtRbacCrossTenantAndMembershipWork() {
        RestClient http = client();

        // 1. Successful registration creates ORGANIZATION_OWNER + refresh token
        AuthResponse ownerAuth = http.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Nova SRE", "Olivia Owner", "olivia@novasre.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(ownerAuth);
        assertEquals(Role.ORGANIZATION_OWNER, ownerAuth.user().role());
        assertNotNull(ownerAuth.token());
        assertTrue(ownerAuth.refreshToken().startsWith("lo_rt_"));

        // 2. Duplicate email returns 409 Conflict
        HttpClientErrorException dupEmail = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RegisterRequest("Other Org", "Olivia Clone", "OLIVIA@novasre.io", "Password123!"))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.CONFLICT, dupEmail.getStatusCode());

        // 3. Invalid credentials rejected with 400 Bad Request
        HttpClientErrorException badCreds = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new LoginRequest("olivia@novasre.io", "WrongPassword!"))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.BAD_REQUEST, badCreds.getStatusCode());

        // 4. Unauthorized API call without token returns 401 Unauthorized
        HttpClientErrorException unauth = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/organizations/current")
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.UNAUTHORIZED, unauth.getStatusCode());

        // 5. Expired JWT rejected with 401 Unauthorized
        String expiredToken = jwtService.generateToken(
                new LiveOpsPrincipal(
                        ownerAuth.user().id(),
                        ownerAuth.user().tenantId(),
                        ownerAuth.user().email(),
                        ownerAuth.user().fullName(),
                        Role.ORGANIZATION_OWNER
                ),
                -5000L
        );
        HttpClientErrorException expiredEx = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/organizations/current")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.UNAUTHORIZED, expiredEx.getStatusCode());

        // 6. Refresh token rotation works and old refresh token cannot be reused; logout revokes it
        AuthResponse refreshed = http.post().uri("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefreshTokenRequest(ownerAuth.refreshToken()))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(refreshed);
        assertNotEquals(ownerAuth.refreshToken(), refreshed.refreshToken());

        assertThrows(HttpClientErrorException.BadRequest.class, () ->
                http.post().uri("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RefreshTokenRequest(ownerAuth.refreshToken()))
                        .retrieve()
                        .toBodilessEntity()
        );

        http.post().uri("/api/v1/auth/logout")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LogoutRequest(refreshed.refreshToken()))
                .retrieve()
                .toBodilessEntity();

        assertThrows(HttpClientErrorException.BadRequest.class, () ->
                http.post().uri("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RefreshTokenRequest(refreshed.refreshToken()))
                        .retrieve()
                        .toBodilessEntity()
        );

        // 7. Organization update & membership changes (invite ADMIN, ENGINEER, VIEWER)
        OrganizationView updatedOrg = http.patch().uri("/api/v1/organizations/current")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateOrganizationRequest("Nova SRE Cloud"))
                .retrieve()
                .body(OrganizationView.class);
        assertNotNull(updatedOrg);
        assertEquals("Nova SRE Cloud", updatedOrg.name());

        UserView adminUser = http.post().uri("/api/v1/organizations/current/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Adam Admin", "adam@novasre.io", "Password123!", Role.ADMIN))
                .retrieve()
                .body(UserView.class);
        UserView engineerUser = http.post().uri("/api/v1/organizations/current/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Eli Engineer", "eli@novasre.io", "Password123!", Role.ENGINEER))
                .retrieve()
                .body(UserView.class);
        UserView viewerUser = http.post().uri("/api/v1/organizations/current/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Vera Viewer", "vera@novasre.io", "Password123!", Role.VIEWER))
                .retrieve()
                .body(UserView.class);
        assertNotNull(adminUser);
        assertNotNull(engineerUser);
        assertNotNull(viewerUser);

        AuthResponse adminAuth = http.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("adam@novasre.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        AuthResponse engineerAuth = http.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("eli@novasre.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        AuthResponse viewerAuth = http.post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("vera@novasre.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(adminAuth);
        assertNotNull(engineerAuth);
        assertNotNull(viewerAuth);

        // Role restrictions: VIEWER & ENGINEER cannot change member roles; ADMIN cannot demote OWNER
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.patch().uri("/api/v1/organizations/current/members/" + viewerUser.id() + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerAuth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateMemberRoleRequest(Role.ENGINEER))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.patch().uri("/api/v1/organizations/current/members/" + ownerAuth.user().id() + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAuth.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateMemberRoleRequest(Role.VIEWER))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        // Last owner cannot demote themselves
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                http.patch().uri("/api/v1/organizations/current/members/" + ownerAuth.user().id() + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateMemberRoleRequest(Role.ADMIN))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        // ADMIN can change ENGINEER -> VIEWER, and OWNER can remove member
        OrganizationMemberView demoted = http.patch()
                .uri("/api/v1/organizations/current/members/" + engineerUser.id() + "/role")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAuth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateMemberRoleRequest(Role.VIEWER))
                .retrieve()
                .body(OrganizationMemberView.class);
        assertNotNull(demoted);
        assertEquals(Role.VIEWER, demoted.role());

        // Cross-tenant isolation: Register second org and verify it cannot view or mutate first org's member
        AuthResponse otherOrg = http.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("Rival Corp", "Rex Owner", "rex@rival.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(otherOrg);

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                http.patch().uri("/api/v1/organizations/current/members/" + viewerUser.id() + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherOrg.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateMemberRoleRequest(Role.ENGINEER))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        http.delete().uri("/api/v1/organizations/current/members/" + viewerUser.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .retrieve()
                .toBodilessEntity();

        List<OrganizationMemberView> membersAfter = http.get().uri("/api/v1/organizations/current/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshed.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(membersAfter);
        assertEquals(3, membersAfter.size());
    }
}
