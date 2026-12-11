from __future__ import annotations

import hashlib
import re
import numpy as np
from sklearn.cluster import AgglomerativeClustering

from ..config import MODEL_VERSION, LazyModelBundle
from ..schemas import (
    FingerprintInput,
    FingerprintResponse,
    SimilarIncidentMatch,
    SimilarIncidentsRequest,
    SimilarIncidentsResponse,
)

NOISE_PATTERN = re.compile(
    r"\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b"
    r"|\b\d{4}-\d{2}-\d{2}[tT\s]\d{2}:\d{2}:\d{2}(?:\.\d+)?[zZ]?\b"
    r"|\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b"
    r"|\b\d+(?:ms|us|ns|s|m|h|kb|mb|gb)?\b"
)


def normalize_incident_text(item: FingerprintInput | dict) -> tuple[str, list[str]]:
    if isinstance(item, dict):
        service = str(item.get("serviceName") or "unknown")
        title = str(item.get("title") or "")
        desc = str(item.get("description") or "")
        logs = " ".join(str(x) for x in item.get("logMessages", []))
        labels = " ".join(f"{k}={v}" for k, v in (item.get("alertLabels") or {}).items())
    else:
        service = item.serviceName or "unknown"
        title = item.title or ""
        desc = item.description or ""
        logs = " ".join(item.logMessages)
        labels = " ".join(f"{k}={v}" for k, v in item.alertLabels.items())

    raw = f"{service} {title} {desc} {logs} {labels}".lower()
    cleaned = NOISE_PATTERN.sub(" ", raw)
    tokens = [tok for tok in re.findall(r"[a-z][a-z0-9_-]{1,32}", cleaned)]
    seen: dict[str, int] = {}
    for tok in tokens:
        seen[tok] = seen.get(tok, 0) + 1
    unique_tokens = sorted(seen.keys())[:24]
    normalized_signature = f"{service.lower()}|{' '.join(unique_tokens)}"
    return normalized_signature, unique_tokens


def compute_fingerprint(request: FingerprintInput, bundle: LazyModelBundle) -> FingerprintResponse:
    bundle.ensure_loaded()
    normalized_sig, tokens = normalize_incident_text(request)
    digest = hashlib.sha256(normalized_sig.encode("utf-8")).hexdigest()[:24]

    full_text = f"{request.serviceName} {request.title} {request.description or ''} {' '.join(request.logMessages)}".lower()
    vec = bundle.tfidf_vectorizer.transform([full_text]).toarray()[0]
    feature_names = bundle.tfidf_vectorizer.get_feature_names_out()
    top_indices = np.argsort(vec)[::-1][:8]
    tfidf_tokens = [str(feature_names[i]) for i in top_indices if vec[i] > 0.0]

    return FingerprintResponse(
        fingerprintHash=digest,
        normalizedSignature=normalized_sig,
        topTokens=tfidf_tokens or tokens[:8],
        featureSummary={
            "serviceName": request.serviceName,
            "severity": request.severity,
            "source": request.source,
            "logSampleCount": str(len(request.logMessages)),
        },
        modelVersion=MODEL_VERSION,
    )


def _assign_clusters(cand_vecs: np.ndarray) -> tuple[list[str], int]:
    n = cand_vecs.shape[0]
    if n == 0:
        return [], 0
    if n == 1:
        return ["cluster-0"], 1
    # Guard zero-norm rows so cosine metric never divides by 0
    norms = np.linalg.norm(cand_vecs, axis=1, keepdims=True)
    safe_vecs = np.where(norms > 1e-8, cand_vecs / np.where(norms > 1e-8, norms, 1.0), 1e-4)
    clustering = AgglomerativeClustering(
        n_clusters=None,
        metric="cosine",
        linkage="average",
        distance_threshold=0.65,
    )
    labels = clustering.fit_predict(safe_vecs)
    return [f"cluster-{int(lbl)}" for lbl in labels], int(len(set(labels.tolist())))


def find_similar_incidents(
    request: SimilarIncidentsRequest,
    bundle: LazyModelBundle,
) -> SimilarIncidentsResponse:
    if not request.candidates:
        return SimilarIncidentsResponse(
            matches=[],
            clusterCount=0,
            insufficientData=True,
            uncertainty=1.0,
            modelVersion=MODEL_VERSION,
        )

    bundle.ensure_loaded()
    _, target_tokens = normalize_incident_text(request.target)
    target_token_set = set(target_tokens)
    target_text = (
        f"{request.target.serviceName} {request.target.title} "
        f"{request.target.description or ''} {' '.join(request.target.logMessages)}"
    ).lower()

    candidate_texts = [
        f"{c.serviceName} {c.title} {c.description or ''} {c.resolutionNote or ''}".lower()
        for c in request.candidates
    ]
    matrix = bundle.tfidf_vectorizer.transform([target_text, *candidate_texts]).toarray()
    target_vec = matrix[0]
    cand_matrix = matrix[1:]
    cluster_labels, cluster_count = _assign_clusters(cand_matrix)
    target_norm = float(np.linalg.norm(target_vec))

    matches: list[SimilarIncidentMatch] = []
    for idx, cand in enumerate(request.candidates):
        cand_vec = cand_matrix[idx]
        cand_norm = float(np.linalg.norm(cand_vec))
        cosine = float(np.dot(target_vec, cand_vec) / (target_norm * cand_norm)) if target_norm > 0 and cand_norm > 0 else 0.0

        _, cand_tokens = normalize_incident_text(
            {
                "serviceName": cand.serviceName,
                "title": cand.title,
                "description": cand.description or "",
            }
        )
        cand_token_set = set(cand_tokens)
        shared = sorted(target_token_set.intersection(cand_token_set))
        union_size = max(1, len(target_token_set.union(cand_token_set)))
        jaccard = len(shared) / union_size

        same_service_bonus = 0.15 if cand.serviceName.lower() == request.target.serviceName.lower() else 0.0
        combined = min(0.99, 0.55 * cosine + 0.30 * jaccard + same_service_bonus)
        if combined < 0.08:
            continue

        evidence = [
            f"TF-IDF cosine={cosine:.2f}",
            f"Token Jaccard={jaccard:.2f}",
        ]
        if same_service_bonus > 0:
            evidence.append(f"Same service ({cand.serviceName})")
        if cand.resolvedAt:
            evidence.append(f"Resolved at {cand.resolvedAt}")

        rationale = (
            f"Cluster {cluster_labels[idx]}: Shared {len(shared)} token(s)"
            + (f", same service ({cand.serviceName})" if same_service_bonus > 0 else "")
            + f" (TF-IDF cosine={cosine:.2f}, Jaccard={jaccard:.2f})."
        )
        matches.append(
            SimilarIncidentMatch(
                incidentId=cand.incidentId,
                serviceName=cand.serviceName,
                title=cand.title,
                similarityScore=round(combined, 4),
                sharedTokens=shared[:8],
                resolutionNote=cand.resolutionNote,
                evidence=evidence,
                clusterId=cluster_labels[idx],
                rationale=rationale,
            )
        )

    matches.sort(key=lambda m: m.similarityScore, reverse=True)
    top_matches = matches[: request.topK]
    top_score = top_matches[0].similarityScore if top_matches else 0.0
    uncertainty = round(1.0 - min(0.95, top_score), 4)

    return SimilarIncidentsResponse(
        matches=top_matches,
        clusterCount=cluster_count,
        insufficientData=len(top_matches) == 0,
        uncertainty=uncertainty,
        modelVersion=MODEL_VERSION,
    )
