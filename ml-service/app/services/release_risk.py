from __future__ import annotations

from ..config import MODEL_VERSION, LazyModelBundle
from ..schemas import (
    FingerprintInput,
    ReleaseRiskRequest,
    ReleaseRiskResponse,
    SimilarIncidentsRequest,
)
from .similarity import find_similar_incidents

RISKY_PATH_TOKENS = {
    "retry": 12.0,
    "pool": 12.0,
    "timeout": 10.0,
    "db": 10.0,
    "migration": 14.0,
    "payment": 10.0,
    "config": 8.0,
    "lock": 8.0,
}


def score_release_risk(
    request: ReleaseRiskRequest,
    bundle: LazyModelBundle,
) -> ReleaseRiskResponse:
    evidence: list[str] = []
    policy_violations: list[str] = []
    score = 5.0

    # 1. Historical incident retrieval matching touched services & changed paths
    query_context = (
        f"release {request.versionTag} "
        + " ".join(request.changedServices)
        + " "
        + " ".join(request.changedFiles)
    )
    sim_resp = find_similar_incidents(
        SimilarIncidentsRequest(
            correlationId=request.correlationId,
            tenantId=request.tenantId,
            target=FingerprintInput(
                serviceName=request.serviceName,
                title=f"Release {request.versionTag} affecting {', '.join(request.changedServices) or request.serviceName}",
                description=query_context,
            ),
            candidates=request.historicalIncidents,
            topK=5,
        ),
        bundle,
    )

    top_matches = sim_resp.matches
    if top_matches:
        hist_boost = min(35.0, sum(max(8.0, m.similarityScore * 20.0) for m in top_matches[:3]))
        score += hist_boost
        evidence.append(
            f"Matched {len(top_matches)} historical incident(s) (top similarity={top_matches[0].similarityScore:.2f}: '{top_matches[0].title}')"
        )
    else:
        evidence.append("No close historical failure matches among supplied tenant incidents")

    # 2. Changed files & risky configuration patterns
    matched_risky_tokens: list[str] = []
    files_blob = " ".join(request.changedFiles).lower()
    for token, weight in RISKY_PATH_TOKENS.items():
        if token in files_blob:
            matched_risky_tokens.append(token)
            score += weight * 0.6
    if request.changedFiles:
        evidence.append(
            f"Inspected {len(request.changedFiles)} changed file(s)"
            + (f" (sensitive keywords: {', '.join(sorted(matched_risky_tokens))})" if matched_risky_tokens else "")
        )

    # 3. Blast radius across services & active anomalies
    touched_count = max(1, len(request.changedServices))
    if touched_count > 1:
        score += min(15.0, (touched_count - 1) * 5.0)
        evidence.append(f"Multi-service scope: {touched_count} service(s)")

    if request.activeAnomaliesCount > 0:
        anom_penalty = min(20.0, request.activeAnomaliesCount * 8.0)
        score += anom_penalty
        evidence.append(f"{request.activeAnomaliesCount} active service anomaly signal(s) detected prior to release")

    # 4. Automated test & regression verification results + policy enforcement
    tests = request.testResults
    if tests.failedTests > 0:
        score += min(35.0, 20.0 + tests.failedTests * 5.0)
        policy_violations.append(f"{tests.failedTests} automated test failure(s) reported")
        evidence.append(f"Test suite reported {tests.failedTests} failure(s) out of {tests.totalTests}")
    elif tests.totalTests > 0 and tests.regressionSuitePassed is True:
        score = max(0.0, score - 8.0)
        evidence.append(f"Regression & automated checks passed ({tests.passedTests}/{tests.totalTests})")

    if tests.regressionSuitePassed is False:
        score += 30.0
        policy_violations.append("Regression prevention experiment failed")
    elif request.policy.requireRegressionPass and tests.regressionSuitePassed is None:
        score += 18.0
        policy_violations.append("Policy requires verified regression pass before release")

    bounded_score = round(min(100.0, max(0.0, score)), 2)

    if tests.failedTests > 0 or tests.regressionSuitePassed is False or bounded_score >= request.policy.blockThreshold:
        decision = "BLOCK"
    elif bounded_score >= request.policy.warnThreshold or policy_violations:
        decision = "WARN"
    else:
        decision = "ALLOW"

    signal_coverage = sum([
        1 if request.historicalIncidents else 0,
        1 if request.changedFiles else 0,
        1 if (tests.totalTests > 0 or tests.regressionSuitePassed is not None) else 0,
    ])
    confidence = round(0.45 + 0.16 * signal_coverage, 4)
    uncertainty = round(1.0 - confidence, 4)

    return ReleaseRiskResponse(
        riskScore=bounded_score,
        decision=decision,
        confidence=confidence,
        uncertainty=uncertainty,
        scoringMode="HYBRID_POLICY_AND_SIMILARITY",
        matchedHistoricalIncidents=top_matches,
        evidence=evidence,
        policyViolations=policy_violations,
        modelVersion=MODEL_VERSION,
    )
