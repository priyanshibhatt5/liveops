from __future__ import annotations

import math
import numpy as np

from ..config import MODEL_VERSION, LazyModelBundle
from ..schemas import RecurrenceRiskRequest, RecurrenceRiskResponse


def estimate_recurrence_risk(
    request: RecurrenceRiskRequest,
    bundle: LazyModelBundle,
) -> RecurrenceRiskResponse:
    if request.pastIncidentCount30d < 2:
        return RecurrenceRiskResponse(
            recurrenceProbability=None,
            confidenceInterval=None,
            riskBand="INSUFFICIENT_DATA",
            insufficientData=True,
            fallbackUsed=True,
            contributingFactors=[
                f"Only {request.pastIncidentCount30d} incident(s) in past 30 days; need >= 2 for recurrence estimate."
            ],
            disclaimer="Recurrence estimation calibrated on synthetic ShopFlow episodes; insufficient service history.",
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

    # Wilson-like uncertainty interval inversely proportional to incident sample count
    se = math.sqrt(max(1e-4, prob * (1.0 - prob)) / max(4, request.pastIncidentCount30d + 2))
    half_width = min(0.30, 1.64 * se)
    ci_low = round(max(0.0, prob - half_width), 4)
    ci_high = round(min(1.0, prob + half_width), 4)

    if prob >= 0.70:
        band = "HIGH"
    elif prob >= 0.40:
        band = "MEDIUM"
    else:
        band = "LOW"

    factors: list[str] = []
    if request.pastIncidentCount30d >= 4:
        factors.append(f"High 30d incident frequency ({request.pastIncidentCount30d})")
    if request.reopenedCount > 0:
        factors.append(f"Reopened incidents present ({request.reopenedCount})")
    if request.recentConfigChangesCount > 0:
        factors.append(f"Recent GitHub/config events ({request.recentConfigChangesCount})")
    if request.anomalyCount24h > 0:
        factors.append(f"Active 24h anomalies ({request.anomalyCount24h})")
    if request.slaBreachedCount > 0:
        factors.append(f"SLA breaches observed ({request.slaBreachedCount})")
    if not factors:
        factors.append("Low recent churn and reopened rate")

    return RecurrenceRiskResponse(
        recurrenceProbability=round(prob, 4),
        confidenceInterval=[ci_low, ci_high],
        riskBand=band,
        insufficientData=False,
        fallbackUsed=False,
        contributingFactors=factors,
        disclaimer=(
            "Probability derived from logistic classifier trained on synthetic ShopFlow episodes; treat as triage guidance."
        ),
        modelVersion=MODEL_VERSION,
    )
