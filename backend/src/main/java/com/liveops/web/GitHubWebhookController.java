package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.GitHubIntegrationService;
import com.liveops.web.dto.OperationsDtos.GitHubActivityView;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class GitHubWebhookController {

    private final GitHubIntegrationService githubService;

    public GitHubWebhookController(GitHubIntegrationService githubService) {
        this.githubService = githubService;
    }

    @PostMapping("/api/webhooks/github/{serviceKey}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public List<GitHubActivityView> receiveWebhook(
            @PathVariable String serviceKey,
            @RequestHeader(value = "X-GitHub-Event", defaultValue = "push") String eventType,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            Authentication authentication,
            @RequestBody String rawPayload
    ) {
        LiveOpsPrincipal actor = (authentication != null && authentication.getPrincipal() instanceof LiveOpsPrincipal lp)
                ? lp
                : null;
        return githubService.ingestWebhook(serviceKey, eventType, signature, rawPayload, actor);
    }

    @GetMapping("/api/github/activities")
    public List<GitHubActivityView> listRecent(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return githubService.listRecentForTenant(principal.tenantId());
    }

    @GetMapping("/api/services/{serviceId}/github")
    public List<GitHubActivityView> listByService(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID serviceId
    ) {
        return githubService.listByService(principal.tenantId(), serviceId);
    }
}
