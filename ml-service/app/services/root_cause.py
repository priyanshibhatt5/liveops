from __future__ import annotations

from ..config import MODEL_VERSION
from ..schemas import RootCauseCandidate, RootCauseRequest, RootCauseResponse

CORRELATION_CAVEAT = (
    "Correlational evidence (dependency proximity, anomaly timing, logs, alerts, commits) does not prove root causation."
)


def rank_root_causes(request: RootCauseRequest) -> RootCauseResponse:
    has_signals = bool(
        request.dependencies
        or request.anomalies
        or request.logSignals
        or request.alertSignals
        or request.recentCommits
        or request.similarIncidents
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
                "reasons": [],
            }
        return service_scores[key]

    if request.incidentServiceName:
        entry = ensure_entry(request.incidentServiceId, request.incidentServiceName)
        entry["score"] += 0.12
        entry["evidence"].append(f"Observed incident target: {request.incidentServiceName}")
        entry["reasons"].append("primary incident service (+0.12)")

    upstream_targets: set[str] = set()
    for edge in request.dependencies:
        if request.incidentServiceId and edge.sourceServiceId == request.incidentServiceId:
            upstream_targets.add(edge.dependsOnServiceId.lower())
            dep_entry = ensure_entry(edge.dependsOnServiceId, edge.dependsOnServiceName)
            dep_entry["score"] += 0.18
            dep_entry["evidence"].append(
                f"Observed topology edge: {edge.sourceServiceName} depends on {edge.dependsOnServiceName}"
            )
            dep_entry["reasons"].append("upstream dependency (+0.18)")
        else:
            ensure_entry(edge.dependsOnServiceId, edge.dependsOnServiceName)
            ensure_entry(edge.sourceServiceId, edge.sourceServiceName)

    for anom in request.anomalies:
        entry = ensure_entry(anom.serviceId, anom.serviceName)
        anom_boost = min(0.35, max(0.08, anom.anomalyScore * 0.05))
        if (anom.serviceId or "").lower() in upstream_targets:
            anom_boost += 0.10
        entry["score"] += anom_boost
        entry["evidence"].append(f"Observed anomaly on {anom.metricName} (score={anom.anomalyScore:.2f})")
        entry["hypotheses"].append(f"Hypothesis: {anom.metricName} degradation on {anom.serviceName} contributed to incident")
        entry["reasons"].append(f"anomaly signal (+{anom_boost:.2f})")

    error_logs = [lg for lg in request.logSignals if lg.level.upper() in {"ERROR", "CRITICAL", "WARN"}]
    if error_logs:
        grouped_counts: dict[str, tuple[str | None, str, str, int]] = {}
        for lg in error_logs:
            k = (lg.serviceId or lg.serviceName).lower()
            prev = grouped_counts.get(k)
            cnt = (prev[3] + 1) if prev else 1
            sample_msg = prev[2] if prev else lg.message[:100]
            grouped_counts[k] = (lg.serviceId, lg.serviceName, sample_msg, cnt)
        for sid, sname, sample_msg, cnt in grouped_counts.values():
            entry = ensure_entry(sid, sname)
            log_boost = min(0.18, 0.06 * cnt)
            entry["score"] += log_boost
            entry["evidence"].append(f"Observed {cnt} error/warn log(s): \"{sample_msg}\"")
            entry["hypotheses"].append(f"Hypothesis: application errors logged in {sname}")
            entry["reasons"].append(f"error logs x{cnt} (+{log_boost:.2f})")

    for al in request.alertSignals:
        if al.status.upper() != "FIRING":
            continue
        entry = ensure_entry(al.serviceId, al.serviceName)
        al_boost = 0.14 if al.severity.upper() in {"CRITICAL", "HIGH"} else 0.08
        entry["score"] += al_boost
        entry["evidence"].append(f"Observed firing alert {al.alertName} ({al.severity})")
        entry["reasons"].append(f"firing {al.severity} alert (+{al_boost:.2f})")

    for commit in request.recentCommits:
        entry = ensure_entry(commit.serviceId, commit.serviceName)
        entry["score"] += 0.20
        short_sha = (commit.commitSha or "")[:7]
        ref = f" [{short_sha}]" if short_sha else ""
        entry["evidence"].append(f"Observed recent change{ref}: {commit.title}")
        entry["hypotheses"].append(f"Hypothesis: recent deployment/commit '{commit.title}' on {commit.serviceName}")
        entry["reasons"].append("recent GitHub change (+0.20)")

    for sim in request.similarIncidents[:3]:
        entry = ensure_entry(None, sim.serviceName)
        sim_boost = min(0.20, sim.similarityScore * 0.20)
        entry["score"] += sim_boost
        entry["evidence"].append(f"Historical match '{sim.title}' (similarity={sim.similarityScore:.2f})")
        entry["reasons"].append(f"historical match (+{sim_boost:.2f})")

    candidates: list[RootCauseCandidate] = []
    for item in service_scores.values():
        if item["score"] <= 0.0 or not item["evidence"]:
            continue
        bounded_score = round(min(0.95, item["score"]), 4)
        hypothesis = (
            item["hypotheses"][0]
            if item["hypotheses"]
            else f"Hypothesis: correlated topology/alert involvement on {item['serviceName']}"
        )
        ranking_reason = "Ranked via " + ", ".join(item["reasons"][:4])
        candidates.append(
            RootCauseCandidate(
                serviceId=item["serviceId"],
                serviceName=item["serviceName"],
                hypothesis=hypothesis,
                score=bounded_score,
                rankingReason=ranking_reason,
                evidence=item["evidence"][:6],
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
