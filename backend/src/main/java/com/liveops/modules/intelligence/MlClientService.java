package com.liveops.modules.intelligence;

import com.liveops.config.MlProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class MlClientService {

    private static final Logger log = LoggerFactory.getLogger(MlClientService.class);
    private static final String HEADER_CORRELATION_ID = "X-Correlation-Id";
    private static final String HEADER_ML_SECRET = "X-LiveOps-ML-Secret";

    public record HistoryPointDto(double value, String recordedAt, String metricName) {}

    public record AnomalyDetectRequestDto(
            String correlationId,
            String tenantId,
            String serviceId,
            String metricName,
            String unit,
            List<HistoryPointDto> history,
            HistoryPointDto currentSample,
            Map<String, Double> auxFeatures
    ) {}

    public record ContributingFeatureDto(String feature, double observedValue, double baselineMean, double zScore) {}

    public record AnomalyDetectResponseDto(
            boolean isAnomaly,
            double anomalyScore,
            double confidence,
            String detectorType,
            String modelVersion,
            boolean insufficientData,
            boolean fallbackUsed,
            String message,
            List<ContributingFeatureDto> contributingFeatures
    ) {}

    public record FingerprintInputDto(
            String incidentId,
            String serviceName,
            String title,
            String description,
            String severity,
            String source,
            List<String> logMessages,
            Map<String, String> alertLabels
    ) {}

    public record FingerprintResponseDto(
            String fingerprintHash,
            String normalizedSignature,
            List<String> topTokens,
            Map<String, String> featureSummary,
            String modelVersion
    ) {}

    public record CandidateHistoricalIncidentDto(
            String incidentId,
            String serviceName,
            String title,
            String description,
            String severity,
            String fingerprint,
            String resolvedAt,
            String resolutionNote
    ) {}

    public record SimilarIncidentsRequestDto(
            String correlationId,
            String tenantId,
            FingerprintInputDto target,
            List<CandidateHistoricalIncidentDto> candidates,
            int topK
    ) {}

    public record SimilarIncidentMatchDto(
            String incidentId,
            String serviceName,
            String title,
            double similarityScore,
            List<String> sharedTokens,
            String resolutionNote,
            List<String> evidence,
            String clusterId,
            String rationale
    ) {}

    public record SimilarIncidentsResponseDto(
            List<SimilarIncidentMatchDto> matches,
            int clusterCount,
            boolean insufficientData,
            double uncertainty,
            String modelVersion
    ) {}

    public record DependencyEdgeDto(
            String sourceServiceId,
            String sourceServiceName,
            String dependsOnServiceId,
            String dependsOnServiceName
    ) {}

    public record AnomalySignalDto(
            String serviceId,
            String serviceName,
            String metricName,
            double anomalyScore,
            String detectedAt
    ) {}

    public record CommitSignalDto(
            String serviceId,
            String serviceName,
            String commitSha,
            String title,
            String author,
            String occurredAt
    ) {}

    public record LogSignalDto(
            String serviceId,
            String serviceName,
            String level,
            String message,
            String loggedAt
    ) {}

    public record AlertSignalDto(
            String serviceId,
            String serviceName,
            String alertName,
            String severity,
            String status,
            String receivedAt
    ) {}

    public record RootCauseRequestDto(
            String correlationId,
            String tenantId,
            String incidentId,
            String incidentServiceId,
            String incidentServiceName,
            String incidentTitle,
            List<DependencyEdgeDto> dependencies,
            List<AnomalySignalDto> anomalies,
            List<LogSignalDto> logSignals,
            List<AlertSignalDto> alertSignals,
            List<CommitSignalDto> recentCommits,
            List<SimilarIncidentMatchDto> similarIncidents
    ) {}

    public record RootCauseCandidateDto(
            String serviceId,
            String serviceName,
            String hypothesis,
            double score,
            String rankingReason,
            List<String> evidence,
            String caveat
    ) {}

    public record RootCauseResponseDto(
            List<RootCauseCandidateDto> candidates,
            boolean insufficientData,
            double uncertainty,
            String modelVersion
    ) {}

    public record RecurrenceRiskRequestDto(
            String correlationId,
            String tenantId,
            String serviceId,
            int pastIncidentCount30d,
            int resolvedCount30d,
            double meanTimeToResolveMinutes,
            int slaBreachedCount,
            int reopenedCount,
            int recentConfigChangesCount,
            int anomalyCount24h
    ) {}

    public record RecurrenceRiskResponseDto(
            Double recurrenceProbability,
            List<Double> confidenceInterval,
            String riskBand,
            String scoringMode,
            Double ruleBasedScore,
            String ruleBasedBand,
            boolean insufficientData,
            boolean fallbackUsed,
            List<String> contributingFactors,
            String disclaimer,
            String modelVersion
    ) {}

    public record CandidateRunbookDto(
            String runbookId,
            String title,
            String markdownSteps,
            String actionLabel,
            String serviceId,
            String serviceName,
            int pastSuccessCount,
            int pastFailureCount
    ) {}

    public record RemediationRankRequestDto(
            String correlationId,
            String tenantId,
            String serviceId,
            String incidentTitle,
            String incidentDescription,
            List<String> faultSignals,
            List<CandidateRunbookDto> candidateRunbooks
    ) {}

    public record RankedRemediationActionDto(
            String runbookId,
            String title,
            String actionLabel,
            double score,
            int historicalSampleCount,
            Double historicalSuccessRate,
            boolean insufficientHistory,
            String rationale
    ) {}

    public record RemediationRankResponseDto(
            List<RankedRemediationActionDto> rankedActions,
            boolean insufficientData,
            boolean approvalRequired,
            String executionMode,
            String modelVersion
    ) {}

    public record ReleaseTestResultsDto(
            int totalTests,
            int passedTests,
            int failedTests,
            Boolean regressionSuitePassed
    ) {}

    public record ReleasePolicyDto(
            double warnThreshold,
            double blockThreshold,
            boolean requireRegressionPass
    ) {}

    public record ReleaseRiskRequestDto(
            String correlationId,
            String tenantId,
            String applicationId,
            String serviceId,
            String serviceName,
            String versionTag,
            String commitSha,
            List<String> changedServices,
            List<String> changedFiles,
            List<CandidateHistoricalIncidentDto> historicalIncidents,
            int activeAnomaliesCount,
            ReleaseTestResultsDto testResults,
            ReleasePolicyDto policy
    ) {}

    public record ReleaseRiskResponseDto(
            double riskScore,
            String decision,
            double confidence,
            double uncertainty,
            String scoringMode,
            List<SimilarIncidentMatchDto> matchedHistoricalIncidents,
            List<String> evidence,
            List<String> policyViolations,
            String modelVersion
    ) {}

    private final MlProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicReference<Instant> circuitOpenUntil = new AtomicReference<>(Instant.EPOCH);

    public MlClientService(MlProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
    }

    public boolean isCircuitOpen() {
        return Instant.now().isBefore(circuitOpenUntil.get());
    }

    public boolean isMlEnabled() {
        return properties.enabled();
    }

    public Map<String, Object> getModelMetadata(String correlationId) {
        if (!properties.enabled() || isCircuitOpen()) {
            return fallbackMetadata();
        }
        try {
            String raw = executeGet("/ml/v1/models/metadata", correlationId);
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = objectMapper.readValue(raw, Map.class);
            Map<String, Object> enriched = new LinkedHashMap<>(parsed);
            enriched.put("mlServiceConnected", true);
            enriched.put("circuitOpen", false);
            return enriched;
        } catch (Exception ex) {
            log.warn("ML metadata lookup failed: {}", ex.getMessage());
            return fallbackMetadata();
        }
    }

    public Optional<AnomalyDetectResponseDto> detectAnomaly(AnomalyDetectRequestDto request) {
        if (!properties.enabled() || isCircuitOpen()) {
            return Optional.empty();
        }
        try {
            AnomalyDetectResponseDto res = postJson("/ml/v1/anomaly/detect", request, AnomalyDetectResponseDto.class, request.correlationId());
            if (res == null || Double.isNaN(res.anomalyScore()) || Double.isInfinite(res.anomalyScore())) {
                return Optional.empty();
            }
            return Optional.of(res);
        } catch (Exception ex) {
            log.warn("ML anomaly detect failed, falling back to Java Z-score: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    public FingerprintResponseDto computeFingerprint(FingerprintInputDto input, String correlationId) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                FingerprintResponseDto res = postJson("/ml/v1/fingerprint", input, FingerprintResponseDto.class, correlationId);
                if (res != null && res.fingerprintHash() != null && !res.fingerprintHash().isBlank()) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML fingerprint failed, using deterministic Java fallback: {}", ex.getMessage());
            }
        }
        String normalized = ((input.serviceName() == null ? "unknown" : input.serviceName()) + "|" +
                (input.title() == null ? "" : input.title()))
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b", " ")
                .replaceAll("\\b\\d+\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();
        String hash = sha256Hex(normalized).substring(0, 24);
        List<String> tokens = Arrays.stream(normalized.replace("|", " ").split("\\s+"))
                .filter(t -> t.length() > 2)
                .distinct()
                .limit(8)
                .toList();
        return new FingerprintResponseDto(hash, normalized, tokens, Map.of("mode", "fallback"), "java-fallback-v1");
    }

    public SimilarIncidentsResponseDto findSimilarIncidents(SimilarIncidentsRequestDto request) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                SimilarIncidentsResponseDto res = postJson(
                        "/ml/v1/incidents/similar", request, SimilarIncidentsResponseDto.class, request.correlationId());
                if (res != null && res.matches() != null) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML similar incidents failed, using Java token fallback: {}", ex.getMessage());
            }
        }
        return fallbackSimilarIncidents(request);
    }

    public RootCauseResponseDto rankRootCauses(RootCauseRequestDto request) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                RootCauseResponseDto res = postJson(
                        "/ml/v1/incidents/root-cause", request, RootCauseResponseDto.class, request.correlationId());
                if (res != null && res.candidates() != null) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML root cause ranking failed, using Java heuristic fallback: {}", ex.getMessage());
            }
        }
        return fallbackRootCause(request);
    }

    public RecurrenceRiskResponseDto estimateRecurrenceRisk(RecurrenceRiskRequestDto request) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                RecurrenceRiskResponseDto res = postJson(
                        "/ml/v1/incidents/recurrence-risk", request, RecurrenceRiskResponseDto.class, request.correlationId());
                if (res != null && res.riskBand() != null) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML recurrence risk failed, using Java fallback: {}", ex.getMessage());
            }
        }
        if (request.pastIncidentCount30d() < 5 || request.resolvedCount30d() < 2) {
            double ruleScore = Math.min(0.95, 0.10 + 0.08 * Math.min(request.pastIncidentCount30d(), 6)
                    + 0.14 * Math.min(request.reopenedCount(), 3)
                    + 0.08 * Math.min(request.recentConfigChangesCount(), 3)
                    + 0.05 * Math.min(request.anomalyCount24h(), 4));
            String ruleBand = ruleScore >= 0.70 ? "HIGH" : (ruleScore >= 0.40 ? "MEDIUM" : "LOW");
            return new RecurrenceRiskResponseDto(
                    null, null, "INSUFFICIENT_DATA", "RULE_BASED_HEURISTIC",
                    Math.round(ruleScore * 10000.0) / 10000.0, ruleBand, true, true,
                    List.of("Observed " + request.pastIncidentCount30d() + " incident(s) (" + request.resolvedCount30d()
                            + " resolved) in 30d; conservative ML requires >= 5 total and >= 2 resolved. Rule score=" + Math.round(ruleScore * 100) + "% (" + ruleBand + ")."),
                    "Rule-based heuristic active due to insufficient labelled history; ML probability withheld.", "java-fallback-v1"
            );
        }
        double score = Math.min(0.95, 0.25 + request.pastIncidentCount30d() * 0.08 + request.reopenedCount() * 0.12);
        String band = score >= 0.70 ? "HIGH" : (score >= 0.40 ? "MEDIUM" : "LOW");
        return new RecurrenceRiskResponseDto(
                Math.round(score * 1000.0) / 1000.0,
                List.of(Math.max(0.0, Math.round((score - 0.15) * 1000.0) / 1000.0),
                        Math.min(1.0, Math.round((score + 0.15) * 1000.0) / 1000.0)),
                band,
                "RULE_BASED_FALLBACK",
                Math.round(score * 1000.0) / 1000.0,
                band,
                false,
                true,
                List.of("30d frequency: " + request.pastIncidentCount30d(), "Reopens: " + request.reopenedCount()),
                "Deterministic fallback estimate (Python ML service inactive/unavailable).",
                "java-fallback-v1"
        );
    }

    public RemediationRankResponseDto rankRemediations(RemediationRankRequestDto request) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                RemediationRankResponseDto res = postJson(
                        "/ml/v1/remediation/rank", request, RemediationRankResponseDto.class, request.correlationId());
                if (res != null && res.rankedActions() != null) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML remediation rank failed, using Java fallback: {}", ex.getMessage());
            }
        }
        List<RankedRemediationActionDto> list = request.candidateRunbooks().stream()
                .map(rb -> {
                    int total = rb.pastSuccessCount() + rb.pastFailureCount();
                    Double rate = total > 0 ? Math.round((rb.pastSuccessCount() / (double) total) * 10000.0) / 10000.0 : null;
                    double serviceBonus = (request.serviceId() != null && request.serviceId().equals(rb.serviceId())) ? 0.35 : 0.10;
                    double s = Math.min(0.95, serviceBonus + (rate != null ? rate * 0.4 : 0.1));
                    return new RankedRemediationActionDto(
                            rb.runbookId(), rb.title(), rb.actionLabel(),
                            Math.round(s * 10000.0) / 10000.0, total, rate, total == 0,
                            total > 0 ? "Service match + historical outcomes (" + rb.pastSuccessCount() + "/" + total + "). Approval required."
                                    : "Insufficient execution history (0 past runs; deterministic recommendation only). Approval required."
                    );
                })
                .sorted(Comparator.comparingDouble(RankedRemediationActionDto::score).reversed())
                .toList();
        return new RemediationRankResponseDto(list, list.isEmpty(), true, "RECOMMENDATION_ONLY", "java-fallback-v1");
    }

    public ReleaseRiskResponseDto evaluateReleaseRisk(ReleaseRiskRequestDto request) {
        if (properties.enabled() && !isCircuitOpen()) {
            try {
                ReleaseRiskResponseDto res = postJson(
                        "/ml/v1/deployments/risk-score", request, ReleaseRiskResponseDto.class, request.correlationId());
                if (res != null && res.decision() != null) {
                    return res;
                }
            } catch (Exception ex) {
                log.warn("ML release risk scoring failed, using Java policy fallback: {}", ex.getMessage());
            }
        }
        return fallbackReleaseRisk(request);
    }

    private Map<String, Object> fallbackMetadata() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("modelVersion", "java-fallback-v1");
        map.put("mlServiceEnabled", properties.enabled());
        map.put("mlServiceConnected", false);
        map.put("circuitOpen", isCircuitOpen());
        map.put("note", properties.enabled()
                ? "ML service unavailable or circuit open; Java deterministic fallbacks active."
                : "Python ML integration disabled (liveops.ml.enabled=false); deterministic Java fallbacks active.");
        return map;
    }

    private SimilarIncidentsResponseDto fallbackSimilarIncidents(SimilarIncidentsRequestDto request) {
        if (request.candidates().isEmpty()) {
            return new SimilarIncidentsResponseDto(List.of(), 0, true, 1.0, "java-fallback-v1");
        }
        Set<String> targetTokens = tokenize(request.target().serviceName() + " " + request.target().title());
        List<SimilarIncidentMatchDto> matches = new ArrayList<>();
        for (CandidateHistoricalIncidentDto cand : request.candidates()) {
            Set<String> candTokens = tokenize(cand.serviceName() + " " + cand.title() + " " +
                    (cand.description() != null ? cand.description() : ""));
            List<String> shared = targetTokens.stream().filter(candTokens::contains).sorted().toList();
            Set<String> union = new HashSet<>(targetTokens);
            union.addAll(candTokens);
            double jaccard = union.isEmpty() ? 0.0 : shared.size() / (double) union.size();
            double sameSvc = cand.serviceName().equalsIgnoreCase(request.target().serviceName()) ? 0.15 : 0.0;
            double score = Math.min(0.95, jaccard + sameSvc);
            if (score >= 0.12) {
                matches.add(new SimilarIncidentMatchDto(
                        cand.incidentId(), cand.serviceName(), cand.title(),
                        Math.round(score * 10000.0) / 10000.0, shared,
                        cand.resolutionNote(),
                        List.of("Lexical Jaccard=" + Math.round(jaccard * 100.0) / 100.0),
                        "fallback-cluster-0",
                        "Java fallback lexical match (" + shared.size() + " shared token(s))."
                ));
            }
        }
        matches.sort(Comparator.comparingDouble(SimilarIncidentMatchDto::similarityScore).reversed());
        List<SimilarIncidentMatchDto> top = matches.stream().limit(request.topK()).toList();
        double topScore = top.isEmpty() ? 0.0 : top.getFirst().similarityScore();
        return new SimilarIncidentsResponseDto(top, top.isEmpty() ? 0 : 1, top.isEmpty(), 1.0 - topScore, "java-fallback-v1");
    }

    private ReleaseRiskResponseDto fallbackReleaseRisk(ReleaseRiskRequestDto request) {
        double score = 5.0;
        List<String> evidence = new ArrayList<>();
        List<String> violations = new ArrayList<>();

        SimilarIncidentsResponseDto sim = fallbackSimilarIncidents(new SimilarIncidentsRequestDto(
                request.correlationId(),
                request.tenantId(),
                new FingerprintInputDto(null, request.serviceName(),
                        "Release " + request.versionTag + " " + String.join(" ", request.changedFiles()),
                        String.join(" ", request.changedServices()), "MEDIUM", "MANUAL", List.of(), Map.of()),
                request.historicalIncidents(),
                3
        ));
        if (!sim.matches().isEmpty()) {
            score += Math.min(35.0, sim.matches().size() * 14.0);
            evidence.add("Matched " + sim.matches().size() + " prior tenant failure(s) for " + request.serviceName());
        }
        String filesBlob = String.join(" ", request.changedFiles()).toLowerCase(Locale.ROOT);
        for (String tok : List.of("retry", "pool", "timeout", "migration", "db", "payment")) {
            if (filesBlob.contains(tok)) {
                score += 8.0;
            }
        }
        if (request.activeAnomaliesCount() > 0) {
            score += Math.min(20.0, request.activeAnomaliesCount() * 8.0);
            evidence.add(request.activeAnomaliesCount() + " active anomaly signal(s) on target service");
        }
        ReleaseTestResultsDto tr = request.testResults();
        if (tr != null) {
            if (tr.failedTests() > 0) {
                score += 30.0;
                violations.add(tr.failedTests() + " test failure(s) reported");
            }
            if (Boolean.FALSE.equals(tr.regressionSuitePassed())) {
                score += 30.0;
                violations.add("Regression prevention check failed");
            } else if (request.policy() != null && request.policy().requireRegressionPass() && tr.regressionSuitePassed() == null) {
                score += 18.0;
                violations.add("Policy requires verified regression suite pass");
            }
        }
        double bounded = Math.min(100.0, Math.round(score * 100.0) / 100.0);
        double warnT = request.policy() != null ? request.policy().warnThreshold() : 40.0;
        double blockT = request.policy() != null ? request.policy().blockThreshold() : 70.0;
        String decision = (bounded >= blockT || (tr != null && (tr.failedTests() > 0 || Boolean.FALSE.equals(tr.regressionSuitePassed()))))
                ? "BLOCK"
                : (bounded >= warnT || !violations.isEmpty() ? "WARN" : "ALLOW");
        return new ReleaseRiskResponseDto(
                bounded, decision, 0.60, 0.40, "JAVA_RULE_FALLBACK",
                sim.matches(), evidence, violations, "java-fallback-v1"
        );
    }

    private RootCauseResponseDto fallbackRootCause(RootCauseRequestDto request) {
        List<RootCauseCandidateDto> candidates = new ArrayList<>();
        String caveat = "Correlational evidence only (dependency/anomaly/log/alert overlap does not prove root causation).";
        if (request.incidentServiceName() != null) {
            List<String> ev = new ArrayList<>();
            ev.add("Primary affected service: " + request.incidentServiceName());
            for (AnomalySignalDto a : request.anomalies()) {
                if (a.serviceName().equalsIgnoreCase(request.incidentServiceName())) {
                    ev.add("Anomaly on " + a.metricName() + " (score=" + a.anomalyScore() + ")");
                }
            }
            if (request.logSignals() != null && !request.logSignals().isEmpty()) {
                ev.add("Observed " + request.logSignals().size() + " recent log signal(s)");
            }
            if (request.alertSignals() != null && !request.alertSignals().isEmpty()) {
                ev.add("Observed " + request.alertSignals().size() + " correlated alert(s)");
            }
            candidates.add(new RootCauseCandidateDto(
                    request.incidentServiceId(), request.incidentServiceName(),
                    "Hypothesis: correlated signals on " + request.incidentServiceName(), 0.55,
                    "Ranked via fallback affected-service & observed telemetry overlap", ev, caveat
            ));
        }
        return new RootCauseResponseDto(candidates, candidates.isEmpty(), candidates.isEmpty() ? 1.0 : 0.45, "java-fallback-v1");
    }

    private <T> T postJson(String path, Object payload, Class<T> responseType, String correlationId) throws Exception {
        String body = objectMapper.writeValueAsString(payload);
        Exception lastEx = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                HttpRequest.Builder req = HttpRequest.newBuilder()
                        .uri(URI.create(stripTrailingSlash(properties.baseUrl()) + path))
                        .timeout(Duration.ofMillis(properties.readTimeoutMs()))
                        .header("Content-Type", "application/json")
                        .header(HEADER_CORRELATION_ID, correlationId == null ? "" : correlationId)
                        .POST(HttpRequest.BodyPublishers.ofString(body));
                if (properties.sharedSecret() != null && !properties.sharedSecret().isBlank()) {
                    req.header(HEADER_ML_SECRET, properties.sharedSecret());
                }
                HttpResponse<String> response = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    recordSuccess();
                    return objectMapper.readValue(response.body(), responseType);
                }
                throw new IllegalStateException("ML HTTP " + response.statusCode());
            } catch (Exception ex) {
                lastEx = ex;
            }
        }
        recordFailure();
        throw lastEx;
    }

    private String executeGet(String path, String correlationId) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder()
                .uri(URI.create(stripTrailingSlash(properties.baseUrl()) + path))
                .timeout(Duration.ofMillis(properties.readTimeoutMs()))
                .header(HEADER_CORRELATION_ID, correlationId == null ? "" : correlationId)
                .GET();
        if (properties.sharedSecret() != null && !properties.sharedSecret().isBlank()) {
            req.header(HEADER_ML_SECRET, properties.sharedSecret());
        }
        HttpResponse<String> response = httpClient.send(req.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            recordSuccess();
            return response.body();
        }
        recordFailure();
        throw new IllegalStateException("ML GET failed with HTTP " + response.statusCode());
    }

    private void recordSuccess() {
        consecutiveFailures.set(0);
        circuitOpenUntil.set(Instant.EPOCH);
    }

    private void recordFailure() {
        int fails = consecutiveFailures.incrementAndGet();
        if (fails >= properties.circuitBreakerFailureThreshold()) {
            circuitOpenUntil.set(Instant.now().plusSeconds(properties.circuitBreakerOpenSeconds()));
            log.warn("Opened ML circuit breaker for {}s after {} consecutive failures",
                    properties.circuitBreakerOpenSeconds(), fails);
        }
    }

    private static String stripTrailingSlash(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private static Set<String> tokenize(String text) {
        Set<String> out = new HashSet<>();
        for (String tok : text.toLowerCase(Locale.ROOT).split("[^a-z0-9_-]+")) {
            if (tok.length() > 2) {
                out.add(tok);
            }
        }
        return out;
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
