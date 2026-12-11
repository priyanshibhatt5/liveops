package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.service.GitHubIntegrationService;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import com.liveops.web.dto.IncidentDtos.CreateIncidentRequest;
import com.liveops.web.dto.IncidentDtos.IncidentEventView;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.OperationsDtos.*;
import com.liveops.web.dto.ServiceDtos.CreateServiceRequest;
import com.liveops.web.dto.ServiceDtos.ServiceView;
import org.junit.jupiter.api.Test;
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
        "spring.datasource.url=jdbc:h2:mem:liveops_gh_rb_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class GitHubRunbookAndNotificationsTest {

    @LocalServerPort
    private int port;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void githubHmacWebhookRunbooksAndSmartNotificationChannelsWork() {
        RestClient http = client();

        AuthResponse auth = http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("DevOps Corp", "Sam Admin", "sam@devops.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(auth);
        assertEquals(Role.ORGANIZATION_OWNER, auth.user().role());

        // 1. Register service with GitHub repo + webhook secret
        ServiceView svc = http.post().uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "Checkout Service",
                        "https://example.com/health",
                        30,
                        2,
                        "priyanshibhatt5/checkout-svc",
                        "super-secret-gh"
                ))
                .retrieve()
                .body(ServiceView.class);
        assertNotNull(svc);
        assertEquals("priyanshibhatt5/checkout-svc", svc.githubRepo());

        String pushPayload = """
                {
                  "ref": "refs/heads/main",
                  "repository": { "full_name": "priyanshibhatt5/checkout-svc" },
                  "pusher": { "name": "priyanshibhatt5" },
                  "commits": [
                    {
                      "id": "abc1234567890def",
                      "message": "fix: increase Hikari pool timeout",
                      "url": "https://github.com/priyanshibhatt5/checkout-svc/commit/abc1234",
                      "author": { "name": "Priyanshi" }
                    }
                  ]
                }
                """;

        // Missing/bad HMAC signature -> 403 Forbidden
        HttpClientErrorException badSig = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/webhooks/github/" + svc.serviceKey())
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", "sha256=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(pushPayload)
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, badSig.getStatusCode());

        // Valid HMAC signature -> 202 Accepted & persisted
        String validSig = GitHubIntegrationService.computeHmacSha256("super-secret-gh", pushPayload);
        List<GitHubActivityView> activities = http.post().uri("/api/webhooks/github/" + svc.serviceKey())
                .header("X-GitHub-Event", "push")
                .header("X-Hub-Signature-256", validSig)
                .contentType(MediaType.APPLICATION_JSON)
                .body(pushPayload)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(activities);
        assertEquals(1, activities.size());
        assertEquals("abc1234", activities.getFirst().refOrSha());

        // 2. Configure smart EMAIL notification channel for HIGH+ severity
        NotificationChannelView channel = http.post().uri("/api/notification-channels")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateNotificationChannelRequest(
                        "On-Call Email", "EMAIL", "oncall@devops.io", IncidentSeverity.HIGH
                ))
                .retrieve()
                .body(NotificationChannelView.class);
        assertNotNull(channel);
        assertTrue(channel.enabled());

        // Create LOW incident (should NOT trigger HIGH+ channel) and CRITICAL incident (SHOULD trigger)
        IncidentView lowInc = http.post().uri("/api/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(svc.id(), "Minor cache miss", "Low", IncidentSeverity.LOW, null))
                .retrieve()
                .body(IncidentView.class);
        IncidentView critInc = http.post().uri("/api/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(svc.id(), "Checkout 503 outage", "Down", IncidentSeverity.CRITICAL, null))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(lowInc);
        assertNotNull(critInc);

        List<NotificationLogView> logs = http.get().uri("/api/notifications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(logs);
        assertEquals(1, logs.stream().filter(l -> l.incidentId().equals(critInc.id())).count());
        assertEquals(0, logs.stream().filter(l -> l.incidentId().equals(lowInc.id())).count());

        // 3. Create & execute Runbook against the CRITICAL incident
        RunbookView runbook = http.post().uri("/api/runbooks")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateRunbookRequest(
                        svc.id(),
                        "Checkout DB Pool Recovery",
                        "1. Inspect DB pool saturation\n2. Restart read replicas if >95%",
                        "Mark Diagnostics Complete",
                        null
                ))
                .retrieve()
                .body(RunbookView.class);
        assertNotNull(runbook);

        NotificationLogView execResult = http.post().uri("/api/runbooks/" + runbook.id() + "/execute")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ExecuteRunbookRequest(critInc.id()))
                .retrieve()
                .body(NotificationLogView.class);
        assertNotNull(execResult);
        assertEquals("RUNBOOK", execResult.channel());

        List<IncidentEventView> events = http.get().uri("/api/incidents/" + critInc.id() + "/events")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + auth.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(events);
        assertTrue(events.stream().anyMatch(e -> e.message().contains("[Runbook: Checkout DB Pool Recovery]")));
    }
}
