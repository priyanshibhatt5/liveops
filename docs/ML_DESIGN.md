# LiveOps — ML Service Design (`ml-service/`)

The Python FastAPI ML service provides measurable, versioned intelligence capabilities. **Deterministic rules and verified experiment outcomes remain the source of truth** for permissions, execution, and release blocking.

---

## 1. Core Principles
1. **No Fabricated Accuracy:** All models are trained and evaluated on reproducible synthetic + ShopFlow fault-injection datasets (`normal`, `latency_spike`, `error_burst`, `db_pool_exhaustion`, `retry_storm`, `queue_backlog`).
2. **Insufficient Data Guard:** If fewer than `20` baseline metric samples exist for a service, anomaly detection explicitly returns `insufficient_data = true`, `fallback_used = true`, and relies on deterministic rule thresholds rather than emitting bogus ML predictions.
3. **Explainability & Uncertainty:** Every prediction returns `confidence` (or `uncertainty`), `model_version`, and `contributing_features`.

---

## 2. The 8 ML Capabilities (`/ml/v1/*`)

| # | Endpoint | Technique | Input Schema | Output Schema |
|---|---|---|---|---|
| 1 | `POST /ml/v1/anomaly/detect` | `IsolationForest` + feature z-scores | `service_id`, `history[]`, `current_sample` | `is_anomaly`, `anomaly_score`, `confidence`, `contributing_features[]`, `insufficient_data`, `fallback_used`, `model_version` |
| 2 | `POST /ml/v1/fingerprint` | Structured features + `TfidfVectorizer` | `service_name`, `error_type`, `log_excerpt`, `metric_summary` | `fingerprint_hash`, `feature_vector[]`, `top_tokens[]`, `model_version` |
| 3 | `POST /ml/v1/incidents/similar` | Cosine similarity over fingerprint vectors | `target_incident`, `historical_incidents[]`, `top_k` | `matches[]` (`incident_id`, `similarity_score`, `shared_signals[]`), `uncertainty` |
| 4 | `POST /ml/v1/incidents/root-cause` | Weighted scoring (dependency + timing + anomaly + history) | `incident`, `dependencies[]`, `anomalies[]`, `recent_commits[]`, `similar_incidents[]` | `candidates[]` (`service_id`, `hypothesis`, `score`, `evidence[]`) |
| 5 | `POST /ml/v1/incidents/recurrence-risk` | Calibrated `LogisticRegression` | `service_history_stats`, `open_change_signals` | `recurrence_probability`, `confidence_interval`, `risk_band`, `fallback_used` |
| 6 | `POST /ml/v1/scenarios/generate` | Evidence-to-template structured mapper | `incident`, `root_cause`, `telemetry_peak` | `candidate_scenario` (`fault_type`, `parameters`, `expected_assertion`, `review_required=true`) |
| 7 | `POST /ml/v1/deployments/risk-score` | Policy-bounded feature scorer | `changed_services[]`, `changed_files[]`, `similar_incidents[]`, `experiment_results[]` | `risk_score (0-100)`, `recommended_action`, `evidence[]`, `uncertainty` |
| 8 | `POST /ml/v1/remediation/rank` | Historical outcome success rate + signal match | `incident_signals`, `candidate_actions[]`, `past_outcomes[]` | `ranked_actions[]` (`action_key`, `score`, `success_rate`, `rationale`) |

---

## 3. Training & Evaluation Pipeline
* `ml-service/app/training/generate_dataset.py`: Generates labelled time-series and incident scenarios via controlled fault profiles.
* `ml-service/app/training/train.py`: Trains `IsolationForest`, `TfidfVectorizer`, and `LogisticRegression`, computes precision/recall/F1 and PR-AUC on held-out test splits, and serializes artifacts + `eval_report.json` under `ml-service/app/models/v1/`.
* Evaluated honestly in `TESTING.md` and exposed via `GET /ml/v1/models/metadata`.
