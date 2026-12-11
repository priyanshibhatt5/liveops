from __future__ import annotations

from ..config import MODEL_VERSION
from ..schemas import RootCauseCandidate, RootCauseRequest, RootCauseResponse

CORRELATION_CAVEAT = (
    "Correlational evidence (dependency proximity, anomaly timing, recent commits) does not prove root causation."
)


def rank_root_causes(request: RootCauseRequest) -> RootCauseResponse:
    has_signals = bool(
        request.dependencies or request.anomalies or request.recentCommits or request.similarIncidents
    )
    if not has_signals:
        return RootCauseResponse(
            candidates=[],
            insufficientData=True,
            uncertainty=1.0,
            modelVersion=MODEL_VERSION,
        )

    service_scores: dict[str, dict] = {}

    def ensure_entry(service_id: str | None, service_name: str) -> dict:
        key = (service_id or service_name).lower()
        if key not in service_scores:
            service_scores[key] = {
                "serviceId": service_id,
                "serviceName": service_name,
                "score": 0.0,
                "evidence": [],
                "hypotheses": [],
            }
        return service_scores[key]

    # Seed incident primary service lightly
    if request.incidentServiceName:
        entry = ensure_entry(request.incidentServiceId, request.incidentServiceName)
        entry["score"] += 0.15
        entry["evidence"].append(f"Incident opened on {request.incidentServiceName}")

    # Upstream dependencies of the affected service get topological priority
    upstream_targets: set[str] = set()
    for edge in request.dependencies:
        if request.incidentServiceId and edge.sourceServiceId == request.incidentServiceId:
            upstream_targets.add(edge.dependsOnServiceId.lower())
            dep_entry = ensure_entry(edge.dependsOnServiceId, edge.dependsOnServiceName)
            dep_entry["score"] += 0.20
            dep_entry["evidence"].append(
                f"Upstream dependency of {edge.sourceServiceName} -> {edge.dependsOnServiceName}"
            )
        else:
            ensure_entry(edge.dependsOnServiceId, edge.dependsOnServiceName)
            ensure_entry(edge.sourceServiceId, edge.sourceServiceName)

    for anom in request.anomalies:
        entry = ensure_entry(anom.serviceId, anom.serviceName)
        anom_boost = min(0.40, max(0.08, anom.anomalyScore * 0.05))
        if (anom.serviceId or "").lower() in upstream_targets:
            anom_boost += 0.12
        entry["score"] += anom_boost
        entry["evidence"].append(f"Anomaly on {anom.metricName} (score={anom.anomalyScore:.2f})")
        entry["hypotheses"].append(f"{anom.metricName} anomaly correlated on {anom.serviceName}")

    for commit in request.recentCommits:
        entry = ensure_entry(commit.serviceId, commit.serviceName)
        entry["score"] += 0.22
        short_sha = (commit.commitSha or "")[:7]
        ref = f" [{short_sha}]" if short_sha else ""
        entry["evidence"].append(f"Recent code/config event{ref}: {commit.title}")
        entry["hypotheses"].append(f"Recent change '{commit.title}' on {commit.serviceName}")

    for sim in request.similarIncidents[:3]:
        entry = ensure_entry(None, sim.serviceName)
        entry["score"] += min(0.25, sim.similarityScore * 0.25)
        entry["evidence"].append(f"Historical match '{sim.title}' (similarity={sim.similarityScore:.2f})")

    candidates: list[RootCauseCandidate] = []
    for item in service_scores.values():
        if item["score"] <= 0.0 or not item["evidence"]:
            continue
        bounded_score = round(min(0.95, item["score"]), 4)
        hypothesis = (
            item["hypotheses"][0]
            if item["hypotheses"]
            else f"Correlated dependency/incident signal involving {item['serviceName']}"
        )
        candidates.append(
            RootCauseCandidate(
                serviceId=item["serviceId"],
                serviceName=item["serviceName"],
                hypothesis=hypothesis,
                score=bounded_score,
                evidence=item["evidence"][:5],
                caveat=CORRELATION_CAVEAT,
            )
        )

    candidates.sort(key=lambda c: c.score, reverse=True)
    top_score = candidates[0].score if candidates else 0.0
    return RootCauseResponse(
        candidates=candidates[:5],
        insufficientData=len(candidates) == 0,
        uncertainty=round(1.0 - min(0.90, top_score), 4),
        modelVersion=MODEL_VERSION,
    )
