from __future__ import annotations

import math
import numpy as np

from ..config import MODEL_VERSION, LazyModelBundle
from ..schemas import RecurrenceRiskRequest, RecurrenceRiskResponse

MIN_INDEPENDENT_HISTORIES = 5
MIN_RESOLVED_HISTORIES = 2


def estimate_recurrence_risk(
    request: RecurrenceRiskRequest,
    bundle: LazyModelBundle,
) -> RecurrenceRiskResponse:
    # Transparent deterministic rule-based heuristic available whenever history is sparse
    rule_score = min(
        0.95,
        0.10
        + 0.08 * min(request.pastIncidentCount30d, 6)
        + 0.14 * min(request.reopenedCount, 3)
        + 0.08 * min(request.recentConfigChangesCount, 3)
        + 0.05 * min(request.anomalyCount24h, 4),
    )
    rule_band = "HIGH" if rule_score >= 0.70 else ("MEDIUM" if rule_score >= 0.40 else "LOW")

    if request.pastIncidentCount30d < MIN_INDEPENDENT_HISTORIES or request.resolvedCount30d < MIN_RESOLVED_HISTORIES:
        return RecurrenceRiskResponse(
            recurrenceProbability=None,
            confidenceInterval=None,
            riskBand="INSUFFICIENT_DATA",
            scoringMode="RULE_BASED_HEURISTIC",
            ruleBasedScore=round(rule_score, 4),
            ruleBasedBand=rule_band,
            insufficientData=True,
            fallbackUsed=True,
            contributingFactors=[
                f"Observed {request.pastIncidentCount30d} incident(s) ({request.resolvedCount30d} resolved) in 30d; "
                f"ML model requires >= {MIN_INDEPENDENT_HISTORIES} total and >= {MIN_RESOLVED_HISTORIES} resolved histories. "
                f"Transparent rule-based triage score={rule_score:.2f} ({rule_band})."
            ],
            disclaimer=(
                "RULE_BASED_HEURISTIC active due to insufficient labelled history; ML probability withheld rather than fabricated."
            ),
            modelVersion=MODEL_VERSION,
        )

    bundle.ensure_loaded()
    resolved_ratio = min(1.0, request.resolvedCount30d / max(1, request.pastIncidentCount30d))
    features = np.array(
        [[
            float(request.pastIncidentCount30d),
            resolved_ratio,
            float(request.meanTimeToResolveMinutes),
            float(request.slaBreachedCount),
            float(request.reopenedCount),
            float(request.recentConfigChangesCount),
            float(request.anomalyCount24h),
        ]],
        dtype=np.float64,
    )

    scaled = bundle.recurrence_scaler.transform(features)
    prob = float(bundle.recurrence_model.predict_proba(scaled)[0, 1])

    se = math.sqrt(max(1e-4, prob * (1.0 - prob)) / max(6, request.pastIncidentCount30d + 2))
    half_width = min(0.32, 1.64 * se)
    ci_low = round(max(0.0, prob - half_width), 4)
    ci_high = round(min(1.0, prob + half_width), 4)

    band = "HIGH" if prob >= 0.70 else ("MEDIUM" if prob >= 0.40 else "LOW")

    factors: list[str] = []
    if request.pastIncidentCount30d >= 4:
        factors.append(f"30d incident count: {request.pastIncidentCount30d}")
    if request.reopenedCount > 0:
        factors.append(f"Reopened count: {request.reopenedCount}")
    if request.recentConfigChangesCount > 0:
        factors.append(f"Recent GitHub/config changes: {request.recentConfigChangesCount}")
    if request.anomalyCount24h > 0:
        factors.append(f"Recent 24h anomalies: {request.anomalyCount24h}")
    if request.slaBreachedCount > 0:
        factors.append(f"SLA breaches: {request.slaBreachedCount}")
    if not factors:
        factors.append("Low recent churn and reopened rate across >= 5 incidents")

    return RecurrenceRiskResponse(
        recurrenceProbability=round(prob, 4),
        confidenceInterval=[ci_low, ci_high],
        riskBand=band,
        scoringMode="ML_LOGISTIC_REGRESSION",
        ruleBasedScore=round(rule_score, 4),
        ruleBasedBand=rule_band,
        insufficientData=False,
        fallbackUsed=False,
        contributingFactors=factors,
        disclaimer=(
            "Trained on synthetic ShopFlow-derived episodes (7 fault profiles); indicative triage guidance only, not production SLA guarantee."
        ),
        modelVersion=MODEL_VERSION,
    )
