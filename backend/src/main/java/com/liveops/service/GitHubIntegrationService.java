package com.liveops.service;

import com.liveops.domain.GitHubActivity;
import com.liveops.domain.MonitoredService;
import com.liveops.domain.Role;
import com.liveops.repository.GitHubActivityRepository;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.OperationsDtos.GitHubActivityView;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class GitHubIntegrationService {

    private final MonitoredServiceRepository serviceRepository;
    private final GitHubActivityRepository activityRepository;
    private final ObjectMapper objectMapper;

    public GitHubIntegrationService(
            MonitoredServiceRepository serviceRepository,
            GitHubActivityRepository activityRepository,
            ObjectMapper objectMapper
    ) {
        this.serviceRepository = serviceRepository;
        this.activityRepository = activityRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public List<GitHubActivityView> ingestWebhook(
            String serviceKey,
            String eventType,
            String signatureHeader,
            String rawPayload
    ) {
        return ingestWebhook(serviceKey, eventType, signatureHeader, rawPayload, null);
    }

    @Transactional
    public List<GitHubActivityView> ingestWebhook(
            String serviceKey,
            String eventType,
            String signatureHeader,
            String rawPayload,
            LiveOpsPrincipal authenticatedActor
    ) {
        MonitoredService service = serviceRepository.findByServiceKey(serviceKey)
                .orElseThrow(() -> new NotFoundException("Unknown service webhook key"));

        boolean authorizedTenantActor = authenticatedActor != null
                && authenticatedActor.tenantId().equals(service.getTenantId())
                && authenticatedActor.role() != Role.VIEWER;

        if (!authorizedTenantActor) {
            if (service.getGithubWebhookSecret() == null || service.getGithubWebhookSecret().isBlank()) {
                throw new AccessDeniedException("GitHub webhook secret is required for unauthenticated webhook deliveries");
            }
            verifyHmacSignature(service.getGithubWebhookSecret(), signatureHeader, rawPayload);
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception ex) {
            throw new BadRequestException("Invalid JSON GitHub payload");
        }

        String repoName = root.path("repository").path("full_name")
                .asString(service.getGithubRepo() != null ? service.getGithubRepo() : service.getName());
        Instant now = Instant.now();
        List<GitHubActivity> saved = new ArrayList<>();

        if ("push".equalsIgnoreCase(eventType)) {
            String pusher = root.path("pusher").path("name").asString("github");
            JsonNode commits = root.path("commits");
            if (commits.isArray() && !commits.isEmpty()) {
                for (JsonNode commit : commits) {
                    String sha = commit.path("id").asString("");
                    String shortSha = sha.length() >= 7 ? sha.substring(0, 7) : sha;
                    String msg = commit.path("message").asString("Commit pushed").split("\n")[0];
                    String author = commit.path("author").path("name").asString(pusher);
                    String url = commit.path("url").asString("");
                    saved.add(activityRepository.save(new GitHubActivity(
                            UUID.randomUUID(),
                            service.getTenantId(),
                            service.getId(),
                            "PUSH",
                            repoName,
                            author,
                            msg,
                            shortSha,
                            url,
                            now
                    )));
                }
            } else {
                String ref = root.path("ref").asString("refs/heads/main");
                saved.add(activityRepository.save(new GitHubActivity(
                        UUID.randomUUID(),
                        service.getTenantId(),
                        service.getId(),
                        "PUSH",
                        repoName,
                        pusher,
                        "Push to " + ref,
                        ref,
                        root.path("compare").asString(""),
                        now
                )));
            }
        } else if ("pull_request".equalsIgnoreCase(eventType)) {
            String action = root.path("action").asString("updated");
            JsonNode pr = root.path("pull_request");
            String prTitle = pr.path("title").asString("Pull Request");
            int prNum = pr.path("number").asInt(0);
            String actor = pr.path("user").path("login").asString(root.path("sender").path("login").asString("github"));
            String url = pr.path("html_url").asString("");
            saved.add(activityRepository.save(new GitHubActivity(
                    UUID.randomUUID(),
                    service.getTenantId(),
                    service.getId(),
                    "PULL_REQUEST",
                    repoName,
                    actor,
                    "PR #" + prNum + " (" + action + "): " + prTitle,
                    "#" + prNum,
                    url,
                    now
            )));
        } else {
            String actor = root.path("sender").path("login").asString("github");
            saved.add(activityRepository.save(new GitHubActivity(
                    UUID.randomUUID(),
                    service.getTenantId(),
                    service.getId(),
                    eventType != null ? eventType.toUpperCase() : "EVENT",
                    repoName,
                    actor,
                    "GitHub event: " + eventType,
                    null,
                    root.path("repository").path("html_url").asString(""),
                    now
            )));
        }

        return saved.stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<GitHubActivityView> listByService(UUID tenantId, UUID serviceId) {
        serviceRepository.findByIdAndTenantId(serviceId, tenantId)
                .orElseThrow(() -> new NotFoundException("Service not found"));
        return activityRepository.findTop20ByServiceIdAndTenantIdOrderByOccurredAtDesc(serviceId, tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<GitHubActivityView> listRecentForTenant(UUID tenantId) {
        return activityRepository.findTop30ByTenantIdOrderByOccurredAtDesc(tenantId)
                .stream()
                .map(this::toView)
                .toList();
    }

    public static String computeHmacSha256(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC", ex);
        }
    }

    private void verifyHmacSignature(String secret, String signatureHeader, String rawPayload) {
        if (signatureHeader == null || !signatureHeader.startsWith("sha256=")) {
            throw new AccessDeniedException("Missing GitHub X-Hub-Signature-256 header");
        }
        String expected = computeHmacSha256(secret, rawPayload);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signatureHeader.trim().getBytes(StandardCharsets.UTF_8)
        )) {
            throw new AccessDeniedException("Invalid GitHub webhook signature");
        }
    }

    private GitHubActivityView toView(GitHubActivity a) {
        return new GitHubActivityView(
                a.getId(),
                a.getServiceId(),
                a.getEventType(),
                a.getRepoName(),
                a.getActor(),
                a.getTitle(),
                a.getRefOrSha(),
                a.getUrl(),
                a.getOccurredAt()
        );
    }
}
