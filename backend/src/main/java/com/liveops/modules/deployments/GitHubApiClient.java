package com.liveops.modules.deployments;

import com.liveops.service.BadRequestException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

@Component
public class GitHubApiClient {

    public record OAuthTokenResult(String accessToken, List<String> scopes) {}

    public record RepoVerificationResult(
            GitHubPermissionStatus status,
            List<String> scopes,
            String detail
    ) {}

    public record ChangedFilesFetchResult(
            List<String> files,
            boolean permissionComplete,
            String note
    ) {}

    private final GitHubProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public GitHubApiClient(GitHubProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public OAuthTokenResult exchangeOAuthCode(String code, String redirectUri) {
        if (properties.oauthClientId() == null || properties.oauthClientId().isBlank()
                || properties.oauthClientSecret() == null || properties.oauthClientSecret().isBlank()) {
            throw new BadRequestException(
                    "GitHub OAuth app credentials (LIVEOPS_GITHUB_CLIENT_ID / LIVEOPS_GITHUB_CLIENT_SECRET) are not configured");
        }

        StringBuilder form = new StringBuilder()
                .append("client_id=").append(urlEnc(properties.oauthClientId()))
                .append("&client_secret=").append(urlEnc(properties.oauthClientSecret()))
                .append("&code=").append(urlEnc(code));
        if (redirectUri != null && !redirectUri.isBlank()) {
            form.append("&redirect_uri=").append(urlEnc(redirectUri));
        }

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(properties.effectiveOauthTokenUrl()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form.toString()))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BadRequestException("GitHub OAuth token exchange failed with HTTP " + resp.statusCode());
            }
            JsonNode json = objectMapper.readTree(resp.body());
            if (json.has("error") && !json.path("error").asString("").isBlank()) {
                throw new BadRequestException("GitHub OAuth error: " + json.path("error_description").asString(json.path("error").asString("")));
            }
            String accessToken = json.path("access_token").asString("");
            if (accessToken.isBlank()) {
                throw new BadRequestException("GitHub OAuth response did not contain access_token");
            }
            List<String> scopes = parseScopes(json.path("scope").asString(""));
            return new OAuthTokenResult(accessToken, scopes);
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BadRequestException("Failed to contact GitHub OAuth endpoint: " + ex.getMessage());
        }
    }

    public RepoVerificationResult verifyRepositoryAccess(String repoFullName, String token) {
        if (token == null || token.isBlank()) {
            return new RepoVerificationResult(
                    GitHubPermissionStatus.TOKEN_MISSING,
                    List.of(),
                    "No GitHub OAuth or App installation token configured"
            );
        }
        try {
            String url = stripTrailingSlash(properties.effectiveApiBaseUrl()) + "/repos/" + repoFullName;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "LiveOps-ReleaseGate/1.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            List<String> scopes = parseScopes(resp.headers().firstValue("X-OAuth-Scopes").orElse(""));

            if (resp.statusCode() == 401) {
                return new RepoVerificationResult(GitHubPermissionStatus.UNAUTHORIZED, scopes, "GitHub rejected credentials (401)");
            }
            if (resp.statusCode() == 403 || resp.statusCode() == 404) {
                return new RepoVerificationResult(
                        GitHubPermissionStatus.INCOMPLETE_PERMISSIONS,
                        scopes,
                        "Repository unreachable or insufficient token scope (HTTP " + resp.statusCode() + ")"
                );
            }
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                if (!scopes.isEmpty() && !hasSufficientReadScopes(scopes)) {
                    return new RepoVerificationResult(
                            GitHubPermissionStatus.INCOMPLETE_PERMISSIONS,
                            scopes,
                            "Token lacks repo / pull_requests read scope (granted: " + String.join(", ", scopes) + ")"
                    );
                }
                return new RepoVerificationResult(
                        GitHubPermissionStatus.CONNECTED,
                        scopes,
                        "Verified GitHub repository access"
                );
            }
            return new RepoVerificationResult(
                    GitHubPermissionStatus.INCOMPLETE_PERMISSIONS,
                    scopes,
                    "Unexpected GitHub status HTTP " + resp.statusCode()
            );
        } catch (Exception ex) {
            return new RepoVerificationResult(
                    GitHubPermissionStatus.INCOMPLETE_PERMISSIONS,
                    List.of(),
                    "GitHub API verification unreachable: " + ex.getMessage()
            );
        }
    }

    public ChangedFilesFetchResult fetchPullRequestFiles(String repoFullName, int prNumber, String token) {
        if (token == null || token.isBlank()) {
            return new ChangedFilesFetchResult(List.of(), false, "GitHub access token missing; cannot query PR files");
        }
        try {
            String url = stripTrailingSlash(properties.effectiveApiBaseUrl())
                    + "/repos/" + repoFullName + "/pulls/" + prNumber + "/files?per_page=100";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "LiveOps-ReleaseGate/1.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                return new ChangedFilesFetchResult(
                        List.of(),
                        false,
                        "GitHub permission denied when reading PR #" + prNumber + " files (HTTP " + resp.statusCode() + ")"
                );
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return new ChangedFilesFetchResult(
                        List.of(),
                        false,
                        "GitHub API returned HTTP " + resp.statusCode() + " reading PR #" + prNumber + " files"
                );
            }
            JsonNode arr = objectMapper.readTree(resp.body());
            List<String> files = new ArrayList<>();
            if (arr.isArray()) {
                for (JsonNode item : arr) {
                    String filename = item.path("filename").asString("");
                    if (!filename.isBlank()) {
                        files.add(filename);
                    }
                }
            }
            return new ChangedFilesFetchResult(files, true, "Retrieved " + files.size() + " PR files from GitHub API");
        } catch (Exception ex) {
            return new ChangedFilesFetchResult(List.of(), false, "Failed querying PR files: " + ex.getMessage());
        }
    }

    public ChangedFilesFetchResult fetchCommitFiles(String repoFullName, String commitSha, String token) {
        if (token == null || token.isBlank()) {
            return new ChangedFilesFetchResult(List.of(), false, "GitHub access token missing; cannot query commit files");
        }
        try {
            String url = stripTrailingSlash(properties.effectiveApiBaseUrl())
                    + "/repos/" + repoFullName + "/commits/" + commitSha;
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "LiveOps-ReleaseGate/1.0")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                return new ChangedFilesFetchResult(
                        List.of(),
                        false,
                        "GitHub permission denied reading commit " + commitSha + " (HTTP " + resp.statusCode() + ")"
                );
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return new ChangedFilesFetchResult(
                        List.of(),
                        false,
                        "GitHub API returned HTTP " + resp.statusCode() + " reading commit " + commitSha
                );
            }
            JsonNode root = objectMapper.readTree(resp.body());
            List<String> files = new ArrayList<>();
            JsonNode arr = root.path("files");
            if (arr.isArray()) {
                for (JsonNode item : arr) {
                    String filename = item.path("filename").asString("");
                    if (!filename.isBlank()) {
                        files.add(filename);
                    }
                }
            }
            return new ChangedFilesFetchResult(files, true, "Retrieved " + files.size() + " commit files from GitHub API");
        } catch (Exception ex) {
            return new ChangedFilesFetchResult(List.of(), false, "Failed querying commit files: " + ex.getMessage());
        }
    }

    public static List<String> parseScopes(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return List.of();
        }
        return Arrays.stream(headerValue.split("[,\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .distinct()
                .toList();
    }

    public static boolean hasSufficientReadScopes(List<String> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return false;
        }
        Set<String> lower = new HashSet<>();
        for (String s : scopes) {
            lower.add(s.toLowerCase(Locale.ROOT));
        }
        return lower.contains("repo")
                || lower.contains("public_repo")
                || lower.contains("repo:read")
                || (lower.contains("contents:read") && lower.contains("pull_requests:read"))
                || lower.contains("pull_requests:read");
    }

    private static String urlEnc(String v) {
        return URLEncoder.encode(v != null ? v : "", StandardCharsets.UTF_8);
    }

    private static String stripTrailingSlash(String u) {
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }
}
