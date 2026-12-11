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
* `ml-service/app/training/generate_dataset.py`: Executes 60 isolated `ShopFlowSimulator` episodes across `healthy` and controlled fault profiles (`latency_spike`, `payment_timeout`, `retry_storm`, `db_pool_exhaustion`, `queue_backlog`, `http_500`), assigning strict `episode_id` groups, plus 200 synthetic episode-level recurrence records.
* `ml-service/app/training/train.py`: Uses `GroupShuffleSplit` on `episode_id` so no episode spans train and test splits, fits `StandardScaler` + `IsolationForest` strictly on healthy observations within training episodes, fits `TfidfVectorizer` and calibrated `LogisticRegression`, and writes `ml-service/app/models/v1/*.joblib` + `eval_report.json` (`syntheticShopFlowEvaluation: true`).
* **Held-Out Synthetic ShopFlow Benchmark (`ml-v1.0.0`, `eval_report.json`):**
  * **IsolationForest Anomaly Detection:** `trainEpisodes=42`, `testEpisodes=18`, `testSamples=432`, `testAnomalies=120`, `precision=0.8818`, `recall=0.8083`, `f1=0.8435`, `rocAuc=0.9112`, `prAuc=0.8895`.
  * **Recurrence Risk Classifier (`LogisticRegression`):** `trainEpisodes=140`, `testEpisodes=60`, `f1=0.9189`, `rocAuc=0.9641`, `brierScore=0.0788`.
  * **TF-IDF Similarity Vocabulary:** `107` terms.
* **Caveat:** Evaluation metrics measure held-out synthetic ShopFlow fault-injection episodes, not production tenant traffic. Zero-history remediation runbooks explicitly report `historicalSampleCount=0` and `historicalSuccessRate=null`, and root-cause rankings carry explicit correlational caveats.

---

## 4. Java Integration, Circuit Breaker & Fallbacks (`MlClientService`)
* **Authentication & Tenant Isolation:** Java enforces JWT/RBAC (`IncidentIntelligenceController`), loads only tenant-scoped entities from PostgreSQL/H2, and forwards requests over HTTP/1.1 (`HttpClient.Version.HTTP_1_1` to avoid Uvicorn `h2c` upgrade rejections) with `X-LiveOps-ML-Secret` and `X-Correlation-Id`.
* **Timeouts & Circuit Breaker:** Connect timeout `1000ms`, read timeout `6000ms` (allowing lazy scikit-learn artifact load on 4 GB hardware), 1 retry, and an atomic circuit breaker (opens after `3` consecutive failures for `30s`).
* **Graceful Fallbacks:** When `liveops.ml.enabled=false`, ML returns `insufficientData`, or the circuit breaker opens, `BaselineAnomalyService` uses deterministic `BASELINE_ZSCORE_FALLBACK` (`>= 10` samples), and `MlClientService` falls back cleanly to `java-fallback-v1` (SHA-256 normalized signature, lexical Jaccard matching, topological heuristic scoring, deterministic risk score).
