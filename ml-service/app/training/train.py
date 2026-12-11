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


def train_and_persist_all(output_dir: Path | None = None) -> dict:
    target_dir = output_dir or (Path(__file__).resolve().parents[1] / "models" / "v1")
    target_dir.mkdir(parents=True, exist_ok=True)

    # 1. Anomaly Detection (IsolationForest) with strict episode-grouped split
    anom_data = generate_shopflow_anomaly_episodes(num_episodes=60, steps_per_episode=24, seed=42)
    X_a, y_a, ep_a = anom_data["X"], anom_data["y"], anom_data["episodes"]

    splitter = GroupShuffleSplit(n_splits=1, test_size=0.30, random_state=42)
    train_idx, test_idx = next(splitter.split(X_a, y_a, groups=ep_a))

    # Fit scaler & IsolationForest ONLY on healthy observations inside training episodes
    healthy_train_mask = y_a[train_idx] == 0
    X_a_train_healthy = X_a[train_idx][healthy_train_mask]

    anomaly_scaler = StandardScaler()
    X_a_train_scaled = anomaly_scaler.fit_transform(X_a_train_healthy)

    iso_forest = IsolationForest(
        n_estimators=80,
        contamination=0.05,
        random_state=42,
    )
    iso_forest.fit(X_a_train_scaled)

    X_a_test_scaled = anomaly_scaler.transform(X_a[test_idx])
    # IsolationForest outputs -1 for anomaly, 1 for normal; invert decision_function for anomaly score
    raw_preds = iso_forest.predict(X_a_test_scaled)
    y_a_pred = (raw_preds == -1).astype(int)
    y_a_scores = -iso_forest.decision_function(X_a_test_scaled)
    y_a_test = y_a[test_idx]

    anomaly_metrics = {
        "trainEpisodes": int(len(np.unique(ep_a[train_idx]))),
        "testEpisodes": int(len(np.unique(ep_a[test_idx]))),
        "testSamples": int(len(y_a_test)),
        "testAnomalies": int(y_a_test.sum()),
        "precision": round(float(precision_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "recall": round(float(recall_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "f1": round(float(f1_score(y_a_test, y_a_pred, zero_division=0)), 4),
        "rocAuc": round(float(roc_auc_score(y_a_test, y_a_scores)), 4),
        "prAuc": round(float(average_precision_score(y_a_test, y_a_scores)), 4),
    }

    # 2. Incident Fingerprinting & Similarity TF-IDF
    vectorizer = TfidfVectorizer(max_features=1200, ngram_range=(1, 2), stop_words="english")
    vectorizer.fit(INCIDENT_TEXT_TEMPLATES)

    # 3. Recurrence Risk Predictor (LogisticRegression) with held-out episode split
    rec_data = generate_recurrence_episodes(num_samples=200, seed=42)
    X_r, y_r, ep_r = rec_data["X"], rec_data["y"], rec_data["episodes"]
    r_train_idx, r_test_idx = next(GroupShuffleSplit(n_splits=1, test_size=0.30, random_state=42).split(X_r, y_r, groups=ep_r))

    rec_scaler = StandardScaler()
    X_r_train = rec_scaler.fit_transform(X_r[r_train_idx])
    X_r_test = rec_scaler.transform(X_r[r_test_idx])

    rec_model = LogisticRegression(max_iter=300, random_state=42)
    rec_model.fit(X_r_train, y_r[r_train_idx])

    rec_probs = rec_model.predict_proba(X_r_test)[:, 1]
    rec_preds = (rec_probs >= 0.5).astype(int)
    recurrence_metrics = {
        "trainEpisodes": int(len(r_train_idx)),
        "testEpisodes": int(len(r_test_idx)),
        "f1": round(float(f1_score(y_r[r_test_idx], rec_preds, zero_division=0)), 4),
        "rocAuc": round(float(roc_auc_score(y_r[r_test_idx], rec_probs)), 4),
        "brierScore": round(float(brier_score_loss(y_r[r_test_idx], rec_probs)), 4),
    }

    joblib.dump(anomaly_scaler, target_dir / "anomaly_scaler.joblib")
    joblib.dump(iso_forest, target_dir / "isolation_forest.joblib")
    joblib.dump(vectorizer, target_dir / "tfidf_vectorizer.joblib")
    joblib.dump(rec_scaler, target_dir / "recurrence_scaler.joblib")
    joblib.dump(rec_model, target_dir / "recurrence_model.joblib")

    report = {
        "modelVersion": "ml-v1.0.0",
        "trainedAt": datetime.now(timezone.utc).isoformat(),
        "syntheticShopFlowEvaluation": True,
        "leakagePrevention": "GroupShuffleSplit by independent episode_id (healthy-only baseline fit for IsolationForest)",
        "caveat": "Evaluation metrics are measured on held-out synthetic ShopFlow fault-injection episodes, not production tenant traffic.",
        "anomalyDetection": anomaly_metrics,
        "recurrenceRisk": recurrence_metrics,
        "tfidfVocabularySize": int(len(vectorizer.vocabulary_)),
    }
    (target_dir / "eval_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    return report


if __name__ == "__main__":
    summary = train_and_persist_all()
    print(json.dumps(summary, indent=2))
