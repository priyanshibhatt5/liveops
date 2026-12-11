from __future__ import annotations

import numpy as np

from ..config import MODEL_VERSION, LazyModelBundle
from ..schemas import (
    RankedRemediationAction,
    RemediationRankRequest,
    RemediationRankResponse,
)


def rank_remediations(
    request: RemediationRankRequest,
    bundle: LazyModelBundle,
) -> RemediationRankResponse:
    if not request.candidateRunbooks:
        return RemediationRankResponse(
            rankedActions=[],
            insufficientData=True,
            approvalRequired=True,
            executionMode="RECOMMENDATION_ONLY",
            modelVersion=MODEL_VERSION,
        )

    bundle.ensure_loaded()
    incident_text = (
        f"{request.incidentTitle} {request.incidentDescription or ''} {' '.join(request.faultSignals)}"
    ).lower()

    runbook_texts = [
        f"{rb.title} {rb.actionLabel or ''} {rb.markdownSteps} {rb.serviceName or ''}".lower()
        for rb in request.candidateRunbooks
    ]
    matrix = bundle.tfidf_vectorizer.transform([incident_text, *runbook_texts]).toarray()
    inc_vec = matrix[0]
    inc_norm = float(np.linalg.norm(inc_vec))

    ranked: list[RankedRemediationAction] = []
    for idx, rb in enumerate(request.candidateRunbooks):
        rb_vec = matrix[idx + 1]
        rb_norm = float(np.linalg.norm(rb_vec))
        text_sim = float(np.dot(inc_vec, rb_vec) / (inc_norm * rb_norm)) if inc_norm > 0 and rb_norm > 0 else 0.0

        service_match = 0.25 if (request.serviceId and rb.serviceId == request.serviceId) else 0.0

        total_history = rb.pastSuccessCount + rb.pastFailureCount
        insufficient_history = total_history == 0
        if not insufficient_history:
            success_rate: float | None = round(rb.pastSuccessCount / total_history, 4)
            history_boost = 0.25 * success_rate
            history_note = f"Observed outcomes: {rb.pastSuccessCount}/{total_history} successful executions."
        else:
            success_rate = None
            history_boost = 0.0
            history_note = "Insufficient execution history (0 recorded runs; deterministic text/service match only)."

        score = round(min(0.99, 0.50 * text_sim + service_match + history_boost + 0.05), 4)
        rationale = (
            f"Runbook text match={text_sim:.2f}"
            + (", service-scoped" if service_match > 0 else "")
            + f". {history_note} Approval required before execution."
        )

        ranked.append(
            RankedRemediationAction(
                runbookId=rb.runbookId,
                title=rb.title,
                actionLabel=rb.actionLabel,
                score=score,
                historicalSampleCount=total_history,
                historicalSuccessRate=success_rate,
                insufficientHistory=insufficient_history,
                rationale=rationale,
            )
        )

    ranked.sort(key=lambda item: item.score, reverse=True)
    return RemediationRankResponse(
        rankedActions=ranked,
        insufficientData=False,
        approvalRequired=True,
        executionMode="RECOMMENDATION_ONLY",
        modelVersion=MODEL_VERSION,
    )
