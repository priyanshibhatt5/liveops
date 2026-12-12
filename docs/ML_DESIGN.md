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
| 1 | `POST /ml/v1/anomaly/detect` | Hybrid `IsolationForest` + `OneClassSVM` (`rbf`) + Z-score | `service_id`, `history[]`, `current_sample`, `auxFeatures` | `is_anomaly`, `anomaly_score`, `confidence`, `contributing_features[]`, `insufficient_data`, `fallback_used`, `model_version` |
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
* `ml-service/app/training/train.py`: Uses `GroupShuffleSplit` on `episode_id` so no episode spans train and test splits, fits floor-guarded `StandardScaler` (`MIN_HEALTHY_SCALES = [2.0, 2.0, 1.0, 4.0, 5.0]`), `IsolationForest`, and `OneClassSVM(kernel="rbf", nu=0.02)` strictly on healthy observations within training episodes, compares `LocalOutlierFactor` (`novelty=True`), fits `TfidfVectorizer` and calibrated `LogisticRegression`, and persists `ml-service/app/models/v1/*.joblib` + `eval_report.json` (`syntheticShopFlowEvaluation: true`).
* **Root-Cause Investigation & Stabilization of `queue_backlog` (`ml-v1.0.0` → `ml-v1.1.0`):**
  * **Root Cause:** In `shopflow-sim-episodes-v1`, healthy training steps have zero variance on `error_rate_pct` (`0.0`), `db_pool_usage_pct` (`10.0%`), and `worker_queue_depth` (`0.0`). Axis-aligned tree splits inside `IsolationForest` cannot split on constant features (`min == max`), making `IsolationForest` blind to isolated `queue_backlog` episodes where HTTP order/payment latencies remain normal (`72ms`/`43ms`), resulting in `queue_backlog` recall `0.0417` (`1/24`).
  * **Held-Out Synthetic ShopFlow Comparison (`seed=42`, 18 held-out episodes / `432` samples / `120` anomalies):**
    * **`IsolationForest` (`ml-v1.0.0` baseline):** `P=0.8818`, `R=0.8083`, `F1=0.8435`, `FPR=0.0417` (`13/312`), `ROC-AUC=0.9112`, `PR-AUC=0.8895`, `queue_backlog Recall=0.0417` (`1/24`), `TP=97, FN=23`.
    * **`OneClassSVM(rbf, nu=0.02)`:** `P=0.9375`, `R=1.0000`, `F1=0.9677`, `FPR=0.0256` (`8/312`), `ROC-AUC=1.0000`, `PR-AUC=1.0000`, `queue_backlog Recall=1.0000` (`24/24`).
    * **`LocalOutlierFactor(k=20, novelty=True, c=0.03)`:** `P=0.9375`, `R=1.0000`, `F1=0.9677`, `FPR=0.0256` (`8/312`), `ROC-AUC=1.0000`, `PR-AUC=1.0000`, `queue_backlog Recall=1.0000` (`24/24`).
    * **`Hybrid IsoForest + OneClassSVM` (`ml-v1.1.0`, margin `-oc_dec >= 1.1` / `score >= 2.2`):** `P=0.9836`, `R=1.0000`, `F1=0.9917`, `FPR=0.0064` (`2/312`), `ROC-AUC=1.0000`, `PR-AUC=1.0000`, `queue_backlog Recall=1.0000` (`24/24`), `TP=120, FP=2, FN=0, TN=310`.
    * **Gradual Queue Ramp Verification:** Tolerates minor transient bursts (`q=0..4` jobs -> `hybridFlag=false`, `hybridScore=1.059..2.086`) and flags sustained backlog buildup cleanly from `q >= 6` (`hybridScore=2.907..4.172`), whereas baseline `IsolationForest` remained `false` up to `q=50`.
  * **Trade-offs & Caveats:** (1) `OneClassSVM` stores healthy support vectors (`one_class_svm.joblib`) with `O(n_sv * d)` scoring cost, heavier than trees at huge dataset scales. (2) Floor scales (`[2.0, 2.0, 1.0, 4.0, 5.0]`) encode quiet-window operational headroom (`~5` jobs); services with higher steady-state queue depths must retrain on service-specific healthy data. (3) Improved metrics hold strictly on synthetic ShopFlow episodes and do **not** claim real-world production accuracy.
  * **TF-IDF Similarity & Clustering (`6` held-out paraphrased fault queries):** `top1Accuracy=1.0`, `top3Accuracy=1.0` (`107` vocabulary terms), paired with `AgglomerativeClustering` (`metric="cosine"`, `distance_threshold=0.65`) returning `clusterId`, `resolutionNote`, and `evidence[]`.
  * **Root-Cause Ranking (`4` propagation scenarios):** `scenarioCount=4`, `top1Accuracy=1.0`, `top3Accuracy=1.0`.
  * **Recurrence Risk Classifier (`LogisticRegression`):** `trainEpisodes=140`, `testEpisodes=60` (`positiveRateTest=0.6333`), `precision=0.9444`, `recall=0.8947`, `f1=0.9189`, `falsePositiveRate=0.0909`, `rocAuc=0.9641`, `prAuc=0.9801`, `brierScore=0.0788`. Confusion matrix: `TP=34, FP=2, FN=4, TN=20`. When `< 5` total or `< 2` resolved 30d incidents exist, the service switches explicitly to `scoringMode=RULE_BASED_HEURISTIC` (`insufficientData=true`, `recurrenceProbability=null`).
  * **Release Risk Evaluation (`POST /ml/v1/deployments/risk-score`):** Hybrid similarity + changed-file sensitivity + test/regression outcomes + configurable `warnThreshold`/`blockThreshold`/`requireRegressionPass` returning `ALLOW`/`WARN`/`BLOCK`.
  * **Protected Startup & Endpoints:** `LIVEOPS_ML_ENV=production` fails startup (`RuntimeError`) when `LIVEOPS_ML_SHARED_SECRET` is missing or a dev placeholder; `POST /ml/v1/models/train` requires `X-LiveOps-Admin-Key` / `X-LiveOps-ML-Secret` (`401`/`403`); `GET /ml/v1/models/evaluation` returns the persisted report.
  * **Root-Cause & Remediation Integrity:** Root-cause ranking emits explicit `rankingReason`, `observedEvidence`, `hypothesis`, and correlational caveats. Zero-history remediation runbooks explicitly emit `insufficientHistory=true`, `historicalSampleCount=0`, `historicalSuccessRate=null`, `executionMode=RECOMMENDATION_ONLY`, and `approvalRequired=true`.

---

## 4. Java Integration, Circuit Breaker & Fallbacks (`MlClientService`)
* **Authentication & Tenant Isolation:** Java enforces JWT/RBAC (`IncidentIntelligenceController`), loads only tenant-scoped entities from PostgreSQL/H2, and forwards requests over HTTP/1.1 (`HttpClient.Version.HTTP_1_1` to avoid Uvicorn `h2c` upgrade rejections) with `X-LiveOps-ML-Secret` and `X-Correlation-Id`.
* **Timeouts & Circuit Breaker:** Connect timeout `1000ms`, read timeout `6000ms` (allowing lazy scikit-learn artifact load on 4 GB hardware), 1 retry, and an atomic circuit breaker (opens after `3` consecutive failures for `30s`).
* **Measured Latency & Packaging:** Packaged in `ml-service/Dockerfile` (Python 3.12-slim, Uvicorn single worker, `/health` probe); direct `POST /ml/v1/anomaly/detect` inference measured at `p50 197.14ms` (`avg 228.06ms`, `p95 456.04ms` over 15 calls locally).
* **Graceful Fallbacks:** When `liveops.ml.enabled=false`, ML returns `insufficientData`, or the circuit breaker opens, `BaselineAnomalyService` uses deterministic `BASELINE_ZSCORE_FALLBACK` (`>= 10` samples), and `MlClientService` falls back cleanly to `java-fallback-v1` (SHA-256 normalized signature, lexical Jaccard matching, topological heuristic scoring, deterministic risk score).

---

## 5. Documented Sample Requests

### Anomaly Detection (`POST /ml/v1/anomaly/detect`)
```json
{
  "tenantId": "t-1",
  "serviceId": "svc-payment",
  "metricName": "order_latency_ms",
  "timestamp": "2026-12-11T10:00:00Z",
  "latencyMs": 720.0,
  "errorRate": 45.0,
  "requestVolume": 120.0,
  "cpuUsage": 88.0,
  "memoryUsage": 79.0,
  "history": [{"value": 24.0}, {"value": 25.0}],
  "currentSample": {"value": 720.0}
}
```

### Release Risk (`POST /ml/v1/deployments/risk-score` & Spring Boot `/api/v1/intelligence/release-risk`)
```json
{
  "serviceId": "84065eb6-94a5-47cb-ba12-bfbf6540f905",
  "versionTag": "v2-retry-fix",
  "changedFiles": ["services/payment_retry_pool.py", "config/db_pool.yml"],
  "totalTests": 12,
  "passedTests": 11,
  "failedTests": 1,
  "regressionSuitePassed": false,
  "warnThreshold": 40,
  "blockThreshold": 70,
  "requireRegressionPass": true
}
```
