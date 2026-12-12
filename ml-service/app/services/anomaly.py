from __future__ import annotations

import math
import numpy as np

from ..config import MODEL_VERSION, LazyModelBundle, MlSettings
from ..schemas import AnomalyDetectRequest, AnomalyDetectResponse, ContributingFeature

FEATURE_NAMES = [
    "order_latency_ms",
    "payment_latency_ms",
    "error_rate_pct",
    "db_pool_usage_pct",
    "worker_queue_depth",
]

METRIC_ALIASES = {
    "order_latency_ms": "order_latency_ms",
    "shopflow.order_service.latency_ms": "order_latency_ms",
    "latency_ms": "order_latency_ms",
    "http_latency_ms": "order_latency_ms",
    "payment_latency_ms": "payment_latency_ms",
    "shopflow.payment_service.latency_ms": "payment_latency_ms",
    "error_rate_pct": "error_rate_pct",
    "error_rate": "error_rate_pct",
    "shopflow.payment_service.error_rate": "error_rate_pct",
    "shopflow.order_service.error_rate": "error_rate_pct",
    "db_pool_usage_pct": "db_pool_usage_pct",
    "db_pool_usage": "db_pool_usage_pct",
    "shopflow.database.pool_usage_pct": "db_pool_usage_pct",
    "worker_queue_depth": "worker_queue_depth",
    "queue_depth": "worker_queue_depth",
    "shopflow.worker.queue_depth": "worker_queue_depth",
}


def detect_metric_anomaly(
    request: AnomalyDetectRequest,
    bundle: LazyModelBundle,
    settings: MlSettings,
) -> AnomalyDetectResponse:
    values = np.array([p.value for p in request.history], dtype=np.float64)
    if len(values) < settings.min_anomaly_samples:
        return AnomalyDetectResponse(
            isAnomaly=False,
            anomalyScore=0.0,
            confidence=0.0,
            detectorType="ISOLATION_FOREST_ML",
            modelVersion=MODEL_VERSION,
            insufficientData=True,
            fallbackUsed=True,
            message=f"Need at least {settings.min_anomaly_samples} samples; received {len(values)}.",
            contributingFeatures=[],
        )

    bundle.ensure_loaded()
    mean = float(np.mean(values))
    std = float(np.std(values))
    effective_std = max(std, max(abs(mean) * 0.05, 0.5))
    current_val = float(request.currentSample.value)
    series_z = (current_val - mean) / effective_std

    # Start multi-feature vector from healthy scaler means so missing dimensions stay neutral
    baseline_means = bundle.anomaly_scaler.mean_
    baseline_scales = np.where(bundle.anomaly_scaler.scale_ > 1e-6, bundle.anomaly_scaler.scale_, 1.0)
    vector = np.array(baseline_means, dtype=np.float64)

    mapped_features: dict[str, float] = {}
    primary_slot = METRIC_ALIASES.get(request.metricName.lower())
    if primary_slot is not None:
        idx = FEATURE_NAMES.index(primary_slot)
        vector[idx] = current_val
        mapped_features[primary_slot] = current_val

    for raw_key, aux_val in request.auxFeatures.items():
        slot = METRIC_ALIASES.get(raw_key.lower())
        if slot is not None:
            idx = FEATURE_NAMES.index(slot)
            vector[idx] = float(aux_val)
            mapped_features[slot] = float(aux_val)

    explicit_overrides = {
        "order_latency_ms": request.latencyMs,
        "error_rate_pct": request.errorRate,
    }
    for slot, maybe_val in explicit_overrides.items():
        if maybe_val is not None:
            idx = FEATURE_NAMES.index(slot)
            vector[idx] = float(maybe_val)
            mapped_features[slot] = float(maybe_val)

    scaled_vec = bundle.anomaly_scaler.transform(vector.reshape(1, -1))
    decision = float(bundle.isolation_forest.decision_function(scaled_vec)[0])
    iso_pred = int(bundle.isolation_forest.predict(scaled_vec)[0])
    oc_dec = float(-bundle.one_class_svm.decision_function(scaled_vec)[0])

    # Hybrid scoring combines tree isolation (-iso_dec) and RBF OneClassSVM boundary margin (-oc_dec >= 1.1)
    # so shifts along zero-variance healthy baselines (such as worker_queue_depth) are detected cleanly.
    iso_severity = max(0.0, (-decision) * 12.0 + 1.5) if iso_pred == -1 else max(0.0, (-decision) * 6.0)
    oc_severity = max(0.0, oc_dec + 1.1)
    abs_series_z = abs(series_z)
    use_iso = len(mapped_features) >= 2 or primary_slot is not None
    combined_score = max(iso_severity, oc_severity, abs_series_z) if use_iso else abs_series_z
    is_anomaly = bool((use_iso and combined_score >= 2.2 and (iso_pred == -1 or oc_dec >= 1.1)) or abs_series_z >= 3.0)

    # Confidence bounded below 0.99; penalize when sample size is barely over threshold
    sample_factor = min(1.0, len(values) / 60.0)
    raw_conf = 1.0 / (1.0 + math.exp(-0.8 * (combined_score - 2.5)))
    confidence = round(min(0.98, max(0.05, raw_conf * (0.65 + 0.35 * sample_factor))), 4)

    contributions: list[ContributingFeature] = [
        ContributingFeature(
            feature=request.metricName,
            observedValue=round(current_val, 4),
            baselineMean=round(mean, 4),
            zScore=round(series_z, 4),
        )
    ]

    for idx, feat_name in enumerate(FEATURE_NAMES):
        if feat_name in mapped_features and feat_name != request.metricName:
            obs = mapped_features[feat_name]
            b_mean = float(baseline_means[idx])
            feat_z = (obs - b_mean) / float(baseline_scales[idx])
            contributions.append(
                ContributingFeature(
                    feature=feat_name,
                    observedValue=round(obs, 4),
                    baselineMean=round(b_mean, 4),
                    zScore=round(feat_z, 4),
                )
            )

    contributions.sort(key=lambda item: abs(item.zScore), reverse=True)

    return AnomalyDetectResponse(
        isAnomaly=is_anomaly,
        anomalyScore=round(combined_score, 4),
        confidence=confidence,
        detectorType="HYBRID_ISO_OCSVM_ML" if use_iso else "ZSCORE_STATISTICAL_ML",
        modelVersion=MODEL_VERSION,
        insufficientData=False,
        fallbackUsed=False,
        message=(
            f"Anomaly detected on {request.metricName} (score={combined_score:.2f}, z={series_z:.2f})"
            if is_anomaly
            else f"Observed {request.metricName}={current_val:.2f} within learned envelope (score={combined_score:.2f})."
        ),
        contributingFeatures=contributions[:5],
    )
