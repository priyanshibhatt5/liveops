from __future__ import annotations

from datetime import datetime, timezone
import json
from pathlib import Path
import joblib
import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    average_precision_score,
    brier_score_loss,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
    roc_auc_score,
)
from sklearn.model_selection import GroupShuffleSplit
from sklearn.preprocessing import StandardScaler

from .generate_dataset import (
    INCIDENT_TEXT_TEMPLATES,
    generate_recurrence_episodes,
    generate_shopflow_anomaly_episodes,
)
from ..schemas import (
    AlertSignalInput,
    AnomalySignalInput,
    CommitSignalInput,
    DependencyEdgeInput,
    LogSignalInput,
    RootCauseRequest,
)
from ..services.root_cause import rank_root_causes


def _confusion_dict(y_true: np.ndarray, y_pred: np.ndarray) -> dict:
    tn, fp, fn, tp = confusion_matrix(y_true, y_pred, labels=[0, 1]).ravel()
    fpr = fp / max(1, fp + tn)
    return {
        "tn": int(tn),
        "fp": int(fp),
        "fn": int(fn),
        "tp": int(tp),
        "falsePositiveRate": round(float(fpr), 4),
    }


def _evaluate_similarity_ranking(vectorizer: TfidfVectorizer) -> dict:
    """Evaluates Top-1 and Top-3 retrieval accuracy on held-out synthetic incident paraphrases."""
    corpus = [
        ("payment", "payment-service payment gateway timeout repeated retries db_pool_exhaustion"),
        ("db_pool", "database connection pool exhausted active connections saturated timeout"),
        ("order_500", "order-service http 500 internal server error checkout latency"),
        ("worker", "background-worker queue backlog fulfillment jobs stalled drain"),
        ("inventory", "inventory-service upstream response latency spike"),
        ("health_503", "service unavailable 503 health readiness probe failure"),
    ]
    queries = [
        ("payment", "payment gateway timed out after retries causing db saturation"),
        ("db_pool", "postgres connection pool maxed out acquiring connection timeout"),
        ("order_500", "checkout returning 500 errors with slow order latency"),
        ("worker", "pending fulfillment worker queue backlog growing without drain"),
        ("inventory", "high latency spike calling inventory downstream endpoint"),
        ("health_503", "readiness health check returning 503 service unavailable"),
    ]
    corpus_vecs = vectorizer.transform([text for _, text in corpus]).toarray()
    top1_hits = 0
    top3_hits = 0
    for expected_key, query_text in queries:
        q_vec = vectorizer.transform([query_text]).toarray()[0]
        q_norm = float(np.linalg.norm(q_vec))
        scored = []
        for idx, (label, _) in enumerate(corpus):
            c_vec = corpus_vecs[idx]
            c_norm = float(np.linalg.norm(c_vec))
            sim = float(np.dot(q_vec, c_vec) / (q_norm * c_norm)) if q_norm > 0 and c_norm > 0 else 0.0
            scored.append((sim, label))
        scored.sort(key=lambda pair: pair[0], reverse=True)
        ranked_labels = [lbl for _, lbl in scored]
        if ranked_labels[0] == expected_key:
            top1_hits += 1
        if expected_key in ranked_labels[:3]:
            top3_hits += 1

    total = len(queries)
    return {
        "queryCount": total,
        "top1Accuracy": round(top1_hits / max(1, total), 4),
        "top3Accuracy": round(top3_hits / max(1, total), 4),
    }


def _evaluate_root_cause_ranking() -> dict:
    """Evaluates Top-1 and Top-3 root-cause candidate accuracy across synthetic propagation scenarios."""
    scenarios = [
        (
            "database",
            RootCauseRequest(
                tenantId="eval-t",
                incidentId="eval-1",
                incidentServiceId="svc-pay",
                incidentServiceName="payment-service",
                incidentTitle="Checkout failing on DB pool timeout",
                dependencies=[
                    DependencyEdgeInput(
                        sourceServiceId="svc-pay",
                        sourceServiceName="payment-service",
                        dependsOnServiceId="svc-db",
                        dependsOnServiceName="database",
                    ),
                    DependencyEdgeInput(
                        sourceServiceId="svc-order",
                        sourceServiceName="order-service",
                        dependsOnServiceId="svc-pay",
                        dependsOnServiceName="payment-service",
                    ),
                ],
                anomalies=[
                    AnomalySignalInput(
                        serviceId="svc-db",
                        serviceName="database",
                        metricName="db_pool_usage_pct",
                        anomalyScore=7.4,
                    )
                ],
                logSignals=[
                    LogSignalInput(
                        serviceId="svc-db",
                        serviceName="database",
                        level="ERROR",
                        message="FATAL remaining connection slots reserved",
                    )
                ],
            ),
        ),
        (
            "payment-service",
            RootCauseRequest(
                tenantId="eval-t",
                incidentId="eval-2",
                incidentServiceId="svc-order",
                incidentServiceName="order-service",
                incidentTitle="Order latency spiked after payment retry change",
                dependencies=[
                    DependencyEdgeInput(
                        sourceServiceId="svc-order",
                        sourceServiceName="order-service",
                        dependsOnServiceId="svc-pay",
                        dependsOnServiceName="payment-service",
                    ),
                ],
                anomalies=[
                    AnomalySignalInput(
                        serviceId="svc-pay",
                        serviceName="payment-service",
                        metricName="payment_latency_ms",
                        anomalyScore=6.2,
                    )
                ],
                recentCommits=[
                    CommitSignalInput(
                        serviceId="svc-pay",
                        serviceName="payment-service",
                        commitSha="deadbeef",
                        title="Increase payment retry attempts",
                    )
                ],
                alertSignals=[
                    AlertSignalInput(
                        serviceId="svc-pay",
                        serviceName="payment-service",
                        alertName="ShopFlowRetryStormDetected",
                        severity="CRITICAL",
                        status="FIRING",
                    )
                ],
            ),
        ),
        (
            "background-worker",
            RootCauseRequest(
                tenantId="eval-t",
                incidentId="eval-3",
                incidentServiceId="svc-worker",
                incidentServiceName="background-worker",
                incidentTitle="Fulfillment queue stalled",
                anomalies=[
                    AnomalySignalInput(
                        serviceId="svc-worker",
                        serviceName="background-worker",
                        metricName="worker_queue_depth",
                        anomalyScore=4.8,
                    )
                ],
                logSignals=[
                    LogSignalInput(
                        serviceId="svc-worker",
                        serviceName="background-worker",
                        level="ERROR",
                        message="Worker thread pool saturated",
                    )
                ],
            ),
        ),
        (
            "inventory-service",
            RootCauseRequest(
                tenantId="eval-t",
                incidentId="eval-4",
                incidentServiceId="svc-order",
                incidentServiceName="order-service",
                incidentTitle="Inventory timeout propagating to orders",
                dependencies=[
                    DependencyEdgeInput(
                        sourceServiceId="svc-order",
                        sourceServiceName="order-service",
                        dependsOnServiceId="svc-inv",
                        dependsOnServiceName="inventory-service",
                    ),
                ],
                anomalies=[
                    AnomalySignalInput(
                        serviceId="svc-inv",
                        serviceName="inventory-service",
                        metricName="latency_ms",
                        anomalyScore=5.5,
                    )
                ],
            ),
        ),
    ]
    top1 = 0
    top3 = 0
    for expected_svc, req in scenarios:
        res = rank_root_causes(req)
        ranked = [c.serviceName for c in res.candidates]
        if ranked and ranked[0] == expected_svc:
            top1 += 1
        if expected_svc in ranked[:3]:
            top3 += 1

    total = len(scenarios)
    return {
        "scenarioCount": total,
        "top1Accuracy": round(top1 / max(1, total), 4),
        "top3Accuracy": round(top3 / max(1, total), 4),
    }


def train_and_persist_all(output_dir: Path | None = None, seed: int = 42, num_episodes: int = 60) -> dict:
    target_dir = output_dir or (Path(__file__).resolve().parents[1] / "models" / "v1")
    target_dir.mkdir(parents=True, exist_ok=True)

    # 1. Anomaly Detection (IsolationForest) with strict episode-grouped split
    anom_data = generate_shopflow_anomaly_episodes(num_episodes=num_episodes, steps_per_episode=24, seed=seed)
    X_a, y_a, ep_a, prof_a = anom_data["X"], anom_data["y"], anom_data["episodes"], anom_data["profiles"]

    splitter = GroupShuffleSplit(n_splits=1, test_size=0.30, random_state=seed)
    train_idx, test_idx = next(splitter.split(X_a, y_a, groups=ep_a))

    # Fit scaler & IsolationForest ONLY on healthy observations inside training episodes
    healthy_train_mask = y_a[train_idx] == 0
    X_a_train_healthy = X_a[train_idx][healthy_train_mask]

    anomaly_scaler = StandardScaler()
    X_a_train_scaled = anomaly_scaler.fit_transform(X_a_train_healthy)

    iso_forest = IsolationForest(
        n_estimators=80,
        contamination=0.05,
        random_state=seed,
    )
    iso_forest.fit(X_a_train_scaled)

    X_a_test_scaled = anomaly_scaler.transform(X_a[test_idx])
    raw_preds = iso_forest.predict(X_a_test_scaled)
    y_a_pred = (raw_preds == -1).astype(int)
    y_a_scores = -iso_forest.decision_function(X_a_test_scaled)
    y_a_test = y_a[test_idx]
    prof_test = prof_a[test_idx]

    cm_anom = _confusion_dict(y_a_test, y_a_pred)
    per_fault: dict[str, dict] = {}
    for pname in sorted(set(prof_test.tolist())):
        mask = prof_test == pname
        count = int(mask.sum())
        if pname == "healthy":
            per_fault[pname] = {
                "samples": count,
                "falsePositives": int((y_a_pred[mask] == 1).sum()),
                "falsePositiveRate": round(float((y_a_pred[mask] == 1).mean()), 4),
            }
        else:
            per_fault[pname] = {
                "samples": count,
                "detected": int((y_a_pred[mask] == 1).sum()),
                "recall": round(float((y_a_pred[mask] == 1).mean()), 4),
            }

    anomaly_metrics = {
        "trainEpisodes": int(len(np.unique(ep_a[train_idx]))),
        "testEpisodes": int(len(np.unique(ep_a[test_idx]))),
        "testSamples": int(len(y_a_test)),
        "testAnomalies": int(y_a_test.sum()),
        "precision": round(float(precision_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "recall": round(float(recall_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "f1": round(float(f1_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "falsePositiveRate": cm_anom["falsePositiveRate"],
        "rocAuc": round(float(roc_auc_score(y_a_test, y_a_scores)), 4),
        "prAuc": round(float(average_precision_score(y_a_test, y_a_scores)), 4),
        "confusionMatrix": cm_anom,
        "perFaultProfile": per_fault,
    }

    # 2. Incident Fingerprinting & Similarity TF-IDF
    vectorizer = TfidfVectorizer(max_features=1200, ngram_range=(1, 2), stop_words="english")
    vectorizer.fit(INCIDENT_TEXT_TEMPLATES)
    ranking_metrics = _evaluate_similarity_ranking(vectorizer)

    # 3. Recurrence Risk Predictor (LogisticRegression) with held-out episode split
    rec_data = generate_recurrence_episodes(num_samples=200, seed=seed)
    X_r, y_r, ep_r = rec_data["X"], rec_data["y"], rec_data["episodes"]
    r_train_idx, r_test_idx = next(GroupShuffleSplit(n_splits=1, test_size=0.30, random_state=seed).split(X_r, y_r, groups=ep_r))

    rec_scaler = StandardScaler()
    X_r_train = rec_scaler.fit_transform(X_r[r_train_idx])
    X_r_test = rec_scaler.transform(X_r[r_test_idx])

    rec_model = LogisticRegression(max_iter=300, random_state=seed)
    rec_model.fit(X_r_train, y_r[r_train_idx])

    rec_probs = rec_model.predict_proba(X_r_test)[:, 1]
    rec_preds = (rec_probs >= 0.5).astype(int)
    y_r_test = y_r[r_test_idx]
    cm_rec = _confusion_dict(y_r_test, rec_preds)
    recurrence_metrics = {
        "trainEpisodes": int(len(r_train_idx)),
        "testEpisodes": int(len(r_test_idx)),
        "positiveRateTest": round(float(y_r_test.mean()), 4),
        "precision": round(float(precision_score(y_r_test, rec_preds, zero_division=0)), 4),
        "recall": round(float(recall_score(y_r_test, rec_preds, zero_division=0)), 4),
        "f1": round(float(f1_score(y_r_test, rec_preds, zero_division=0)), 4),
        "falsePositiveRate": cm_rec["falsePositiveRate"],
        "rocAuc": round(float(roc_auc_score(y_r_test, rec_probs)), 4),
        "prAuc": round(float(average_precision_score(y_r_test, rec_probs)), 4),
        "brierScore": round(float(brier_score_loss(y_r_test, rec_probs)), 4),
        "confusionMatrix": cm_rec,
    }

    joblib.dump(anomaly_scaler, target_dir / "anomaly_scaler.joblib")
    joblib.dump(iso_forest, target_dir / "isolation_forest.joblib")
    joblib.dump(vectorizer, target_dir / "tfidf_vectorizer.joblib")
    joblib.dump(rec_scaler, target_dir / "recurrence_scaler.joblib")
    joblib.dump(rec_model, target_dir / "recurrence_model.joblib")

    report = {
        "modelVersion": "ml-v1.0.0",
        "datasetVersion": anom_data["datasetVersion"],
        "seed": seed,
        "trainedAt": datetime.now(timezone.utc).isoformat(),
        "syntheticShopFlowEvaluation": True,
        "leakagePrevention": "GroupShuffleSplit by independent episode_id (healthy-only baseline fit for IsolationForest)",
        "caveat": (
            "All metrics measure held-out synthetic ShopFlow fault-injection episodes (7 profiles), "
            "NOT production tenant accuracy."
        ),
        "datasetComposition": {
            "anomalyTotalSamples": int(len(y_a)),
            "anomalyTrainSamples": int(len(train_idx)),
            "anomalyTrainHealthyFitSamples": int(len(X_a_train_healthy)),
            "anomalyTestSamples": int(len(test_idx)),
            "anomalyOverallPositiveRate": round(float(y_a.mean()), 4),
            "recurrenceTotalEpisodes": int(len(y_r)),
            "recurrencePositiveRate": round(float(y_r.mean()), 4),
        },
        "featureSchema": {
            "anomalyFeatures": anom_data["feature_names"],
            "recurrenceFeatures": rec_data["feature_names"],
        },
        "anomalyDetection": anomaly_metrics,
        "similarityRanking": ranking_metrics,
        "rootCauseRanking": _evaluate_root_cause_ranking(),
        "recurrenceRisk": recurrence_metrics,
        "tfidfVocabularySize": int(len(vectorizer.vocabulary_)),
    }
    (target_dir / "eval_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    return report


if __name__ == "__main__":
    summary = train_and_persist_all()
    print(json.dumps(summary, indent=2))
