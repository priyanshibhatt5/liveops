from __future__ import annotations

from pathlib import Path
import tempfile
import unittest
from fastapi.testclient import TestClient
import numpy as np
from sklearn.model_selection import GroupShuffleSplit

from app.config import MlSettings
from app.main import app, get_settings
from app.training.generate_dataset import generate_shopflow_anomaly_episodes
from app.training.train import train_and_persist_all


class MlServiceTestSuite(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.client = TestClient(app)

    def test_episode_group_split_prevents_leakage(self) -> None:
        dataset = generate_shopflow_anomaly_episodes(num_episodes=20, steps_per_episode=12, seed=42)
        X, y, ep = dataset["X"], dataset["y"], dataset["episodes"]
        train_idx, test_idx = next(GroupShuffleSplit(n_splits=1, test_size=0.3, random_state=42).split(X, y, groups=ep))
        train_episodes = set(np.unique(ep[train_idx]).tolist())
        test_episodes = set(np.unique(ep[test_idx]).tolist())
        self.assertEqual(len(train_episodes.intersection(test_episodes)), 0)

    def test_train_and_eval_report_persisted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            report = train_and_persist_all(Path(tmp))
            self.assertTrue(report["syntheticShopFlowEvaluation"])
            self.assertEqual(report["datasetVersion"], "shopflow-sim-episodes-v1")
            self.assertEqual(report["seed"], 42)
            self.assertIn("confusionMatrix", report["anomalyDetection"])
            self.assertIn("falsePositiveRate", report["anomalyDetection"])
            self.assertIn("perFaultProfile", report["anomalyDetection"])
            self.assertIn("top1Accuracy", report["similarityRanking"])
            self.assertIn("top3Accuracy", report["similarityRanking"])
            self.assertIn("top1Accuracy", report["rootCauseRanking"])
            self.assertIn("top3Accuracy", report["rootCauseRanking"])
            self.assertIn("datasetComposition", report)
            self.assertTrue((Path(tmp) / "isolation_forest.joblib").exists())
            self.assertTrue((Path(tmp) / "one_class_svm.joblib").exists())
            self.assertTrue((Path(tmp) / "eval_report.json").exists())
            self.assertIn("anomalyModelComparison", report)
            self.assertGreaterEqual(report["anomalyDetection"]["perFaultProfile"]["queue_backlog"]["recall"], 0.90)
            self.assertLess(report["anomalyModelComparison"]["isolationForestBaseline"]["perFaultProfile"]["queue_backlog"]["recall"], 0.20)

    def test_health_and_model_metadata(self) -> None:
        res = self.client.get("/health")
        self.assertEqual(res.status_code, 200)
        self.assertEqual(res.json()["status"], "UP")

        meta = self.client.get("/ml/v1/models/metadata")
        self.assertEqual(meta.status_code, 200)
        body = meta.json()
        self.assertEqual(body["modelVersion"], "ml-v1.1.0")
        self.assertTrue(body["evaluation"]["syntheticShopFlowEvaluation"])

    def test_anomaly_insufficient_data_below_threshold(self) -> None:
        payload = {
            "correlationId": "corr-1",
            "tenantId": "t-1",
            "serviceId": "s-1",
            "metricName": "order_latency_ms",
            "history": [{"value": 24.0} for _ in range(10)],
            "currentSample": {"value": 850.0},
        }
        res = self.client.post("/ml/v1/anomaly/detect", json=payload)
        self.assertEqual(res.status_code, 200)
        data = res.json()
        self.assertTrue(data["insufficientData"])
        self.assertTrue(data["fallbackUsed"])
        self.assertFalse(data["isAnomaly"])

    def test_anomaly_detects_multivariate_shopflow_spike(self) -> None:
        payload = {
            "correlationId": "corr-2",
            "tenantId": "t-1",
            "serviceId": "s-1",
            "metricName": "order_latency_ms",
            "timestamp": "2026-12-11T10:00:00Z",
            "latencyMs": 720.0,
            "errorRate": 45.0,
            "requestVolume": 120.0,
            "cpuUsage": 88.0,
            "memoryUsage": 79.0,
            "history": [{"value": 25.0 + (i % 3)} for i in range(25)],
            "currentSample": {"value": 720.0},
            "auxFeatures": {
                "payment_latency_ms": 950.0,
                "db_pool_usage_pct": 100.0,
                "worker_queue_depth": 65.0,
            },
        }
        res = self.client.post("/ml/v1/anomaly/detect", json=payload)
        self.assertEqual(res.status_code, 200)
        data = res.json()
        self.assertFalse(data["insufficientData"])
        self.assertTrue(data["isAnomaly"])
        self.assertGreater(data["anomalyScore"], 2.5)
        self.assertGreater(len(data["contributingFeatures"]), 1)

    def test_gradual_queue_backlog_detected_while_minor_jitter_tolerated(self) -> None:
        base_history = [{"value": 71.0 + (i % 4)} for i in range(25)]
        mild = self.client.post(
            "/ml/v1/anomaly/detect",
            json={
                "correlationId": "corr-q-mild",
                "tenantId": "t-1",
                "serviceId": "s-worker",
                "metricName": "order_latency_ms",
                "history": base_history,
                "currentSample": {"value": 72.0},
                "auxFeatures": {"worker_queue_depth": 2.0, "db_pool_usage_pct": 10.8},
            },
        )
        self.assertEqual(mild.status_code, 200)
        self.assertFalse(mild.json()["isAnomaly"])

        gradual = self.client.post(
            "/ml/v1/anomaly/detect",
            json={
                "correlationId": "corr-q-backlog",
                "tenantId": "t-1",
                "serviceId": "s-worker",
                "metricName": "order_latency_ms",
                "history": base_history,
                "currentSample": {"value": 72.0},
                "auxFeatures": {"worker_queue_depth": 16.0, "db_pool_usage_pct": 16.4},
            },
        )
        self.assertEqual(gradual.status_code, 200)
        body = gradual.json()
        self.assertTrue(body["isAnomaly"])
        self.assertEqual(body["detectorType"], "HYBRID_ISO_OCSVM_ML")
        self.assertGreaterEqual(body["anomalyScore"], 2.2)
        self.assertEqual(body["contributingFeatures"][0]["feature"], "worker_queue_depth")

    def test_fingerprint_strips_uuids_and_timestamps(self) -> None:
        payload_a = {
            "serviceName": "payment-service",
            "title": "Payment gateway timeout 550e8400-e29b-41d4-a716-446655440000",
            "description": "At 2026-12-11T10:00:00Z db pool exhausted 10.0.1.42:5432",
            "logMessages": ["Retry attempt 1 failed after 2000ms"],
        }
        payload_b = {
            "serviceName": "payment-service",
            "title": "Payment gateway timeout 123e4567-e89b-12d3-a456-426614174000",
            "description": "At 2026-12-12T15:30:11Z db pool exhausted 10.0.9.99:5432",
            "logMessages": ["Retry attempt 4 failed after 5000ms"],
        }
        res_a = self.client.post("/ml/v1/fingerprint", json=payload_a).json()
        res_b = self.client.post("/ml/v1/fingerprint", json=payload_b).json()
        self.assertEqual(res_a["fingerprintHash"], res_b["fingerprintHash"])

    def test_similar_incidents_and_root_cause_caveat(self) -> None:
        sim_res = self.client.post(
            "/ml/v1/incidents/similar",
            json={
                "tenantId": "t-1",
                "target": {
                    "serviceName": "payment-service",
                    "title": "Payment gateway timeout and db pool exhaustion",
                    "description": "Retry storm saturated postgres connections",
                },
                "candidates": [
                    {
                        "incidentId": "inc-old-1",
                        "serviceName": "payment-service",
                        "title": "Retry storm triggered DB connection pool exhaustion",
                        "description": "Payment timeouts exhausted connections",
                        "resolutionNote": "Capped retry attempts to 1",
                    },
                    {
                        "incidentId": "inc-old-2",
                        "serviceName": "frontend-cdn",
                        "title": "TLS certificate expiry warning on static assets",
                        "description": "Renewed DNS certificate",
                    },
                ],
            },
        )
        self.assertEqual(sim_res.status_code, 200)
        sim_data = sim_res.json()
        self.assertFalse(sim_data["insufficientData"])
        self.assertGreaterEqual(sim_data["clusterCount"], 1)
        self.assertEqual(sim_data["matches"][0]["incidentId"], "inc-old-1")
        self.assertEqual(sim_data["matches"][0]["resolutionNote"], "Capped retry attempts to 1")
        self.assertIsNotNone(sim_data["matches"][0]["clusterId"])
        self.assertGreater(len(sim_data["matches"][0]["evidence"]), 0)

        rc_res = self.client.post(
            "/ml/v1/incidents/root-cause",
            json={
                "tenantId": "t-1",
                "incidentId": "inc-new",
                "incidentServiceId": "svc-pay",
                "incidentServiceName": "payment-service",
                "incidentTitle": "DB pool exhausted after payment retry storm",
                "dependencies": [
                    {
                        "sourceServiceId": "svc-pay",
                        "sourceServiceName": "payment-service",
                        "dependsOnServiceId": "svc-db",
                        "dependsOnServiceName": "database",
                    }
                ],
                "anomalies": [
                    {
                        "serviceId": "svc-db",
                        "serviceName": "database",
                        "metricName": "db_pool_usage_pct",
                        "anomalyScore": 7.5,
                    }
                ],
                "recentCommits": [
                    {
                        "serviceId": "svc-pay",
                        "serviceName": "payment-service",
                        "commitSha": "abc1234",
                        "title": "Increase payment retry attempts to 5",
                    }
                ],
                "logSignals": [
                    {
                        "serviceId": "svc-pay",
                        "serviceName": "payment-service",
                        "level": "ERROR",
                        "message": "Upstream timeout acquiring DB connection",
                    }
                ],
                "alertSignals": [
                    {
                        "serviceId": "svc-pay",
                        "serviceName": "payment-service",
                        "alertName": "ShopFlowRetryStormDetected",
                        "severity": "CRITICAL",
                        "status": "FIRING",
                    }
                ],
                "similarIncidents": sim_data["matches"],
            },
        )
        self.assertEqual(rc_res.status_code, 200)
        rc_data = rc_res.json()
        self.assertGreater(len(rc_data["candidates"]), 0)
        self.assertIn("does not prove root causation", rc_data["candidates"][0]["caveat"])
        self.assertTrue(rc_data["candidates"][0]["rankingReason"].startswith("Ranked via"))

    def test_recurrence_insufficient_and_sufficient(self) -> None:
        low = self.client.post(
            "/ml/v1/incidents/recurrence-risk",
            json={"tenantId": "t-1", "pastIncidentCount30d": 3, "resolvedCount30d": 2},
        ).json()
        self.assertTrue(low["insufficientData"])
        self.assertIsNone(low["recurrenceProbability"])
        self.assertEqual(low["riskBand"], "INSUFFICIENT_DATA")
        self.assertEqual(low["scoringMode"], "RULE_BASED_HEURISTIC")
        self.assertIsNotNone(low["ruleBasedScore"])
        self.assertIn(low["ruleBasedBand"], {"LOW", "MEDIUM", "HIGH"})

        high = self.client.post(
            "/ml/v1/incidents/recurrence-risk",
            json={
                "tenantId": "t-1",
                "pastIncidentCount30d": 7,
                "resolvedCount30d": 4,
                "meanTimeToResolveMinutes": 90.0,
                "slaBreachedCount": 3,
                "reopenedCount": 2,
                "recentConfigChangesCount": 3,
                "anomalyCount24h": 5,
            },
        ).json()
        self.assertFalse(high["insufficientData"])
        self.assertIsNotNone(high["recurrenceProbability"])
        self.assertEqual(len(high["confidenceInterval"]), 2)

    def test_remediation_never_invents_zero_history_success_rate(self) -> None:
        res = self.client.post(
            "/ml/v1/remediation/rank",
            json={
                "tenantId": "t-1",
                "serviceId": "svc-pay",
                "incidentTitle": "Retry storm and DB pool exhaustion on payment-service",
                "candidateRunbooks": [
                    {
                        "runbookId": "rb-1",
                        "title": "Reset retry storm and clear db pool",
                        "markdownSteps": "Disable retry storm flag and reset DB pool",
                        "serviceId": "svc-pay",
                        "pastSuccessCount": 0,
                        "pastFailureCount": 0,
                    },
                    {
                        "runbookId": "rb-2",
                        "title": "Restart background queue worker",
                        "markdownSteps": "Drain dead letters",
                        "serviceId": "svc-worker",
                        "pastSuccessCount": 2,
                        "pastFailureCount": 1,
                    },
                ],
            },
        ).json()
        self.assertFalse(res["insufficientData"])
        self.assertTrue(res["approvalRequired"])
        self.assertEqual(res["executionMode"], "RECOMMENDATION_ONLY")
        rb1 = next(x for x in res["rankedActions"] if x["runbookId"] == "rb-1")
        rb2 = next(x for x in res["rankedActions"] if x["runbookId"] == "rb-2")
        self.assertEqual(rb1["historicalSampleCount"], 0)
        self.assertIsNone(rb1["historicalSuccessRate"])
        self.assertTrue(rb1["insufficientHistory"])
        self.assertEqual(rb2["historicalSampleCount"], 3)
        self.assertAlmostEqual(rb2["historicalSuccessRate"], 0.6667, places=4)
        self.assertFalse(rb2["insufficientHistory"])

    def test_shared_secret_header_enforcement(self) -> None:
        app.dependency_overrides[get_settings] = lambda: MlSettings(shared_secret="secret-xyz")
        try:
            unauth = self.client.get("/ml/v1/models/metadata")
            self.assertEqual(unauth.status_code, 401)
            auth = self.client.get("/ml/v1/models/metadata", headers={"X-LiveOps-ML-Secret": "secret-xyz"})
            self.assertEqual(auth.status_code, 200)
        finally:
            app.dependency_overrides.clear()

    def test_release_risk_and_protected_train_and_evaluation_endpoints(self) -> None:
        release_block = self.client.post(
            "/ml/v1/deployments/risk-score",
            json={
                "tenantId": "t-1",
                "serviceName": "payment-service",
                "versionTag": "v2-retry-fix",
                "changedServices": ["payment-service", "database"],
                "changedFiles": ["services/payment_retry_pool.py"],
                "historicalIncidents": [
                    {
                        "incidentId": "inc-hist-1",
                        "serviceName": "payment-service",
                        "title": "Payment retry storm exhausted DB pool",
                        "resolutionNote": "Lower retry count",
                    }
                ],
                "testResults": {"totalTests": 10, "passedTests": 9, "failedTests": 1, "regressionSuitePassed": False},
                "policy": {"warnThreshold": 40.0, "blockThreshold": 70.0, "requireRegressionPass": True},
            },
        ).json()
        self.assertEqual(release_block["decision"], "BLOCK")
        self.assertGreaterEqual(release_block["riskScore"], 70.0)
        self.assertGreater(len(release_block["policyViolations"]), 0)

        release_allow = self.client.post(
            "/ml/v1/deployments/risk-score",
            json={
                "tenantId": "t-1",
                "serviceName": "payment-service",
                "versionTag": "v2-clean",
                "changedFiles": ["README.md"],
                "testResults": {"totalTests": 12, "passedTests": 12, "failedTests": 0, "regressionSuitePassed": True},
            },
        ).json()
        self.assertEqual(release_allow["decision"], "ALLOW")

        # Evaluation endpoint works cleanly
        eval_res = self.client.get("/ml/v1/models/evaluation")
        self.assertEqual(eval_res.status_code, 200)
        self.assertIn("rootCauseRanking", eval_res.json())

        # Training endpoint rejects unconfigured / unauthorized calls
        app.dependency_overrides[get_settings] = lambda: MlSettings(shared_secret="", admin_secret="")
        try:
            disabled_train = self.client.post("/ml/v1/models/train", json={"seed": 42, "numEpisodes": 60})
            self.assertEqual(disabled_train.status_code, 403)
        finally:
            app.dependency_overrides.clear()

        app.dependency_overrides[get_settings] = lambda: MlSettings(shared_secret="s1", admin_secret="admin-secret-99")
        try:
            unauth_train = self.client.post(
                "/ml/v1/models/train",
                headers={"X-LiveOps-ML-Secret": "s1", "X-LiveOps-Admin-Key": "wrong"},
                json={"seed": 42, "numEpisodes": 60},
            )
            self.assertEqual(unauth_train.status_code, 401)
            ok_train = self.client.post(
                "/ml/v1/models/train",
                headers={"X-LiveOps-ML-Secret": "s1", "X-LiveOps-Admin-Key": "admin-secret-99"},
                json={"seed": 42, "numEpisodes": 60},
            )
            self.assertEqual(ok_train.status_code, 200)
            self.assertEqual(ok_train.json()["modelVersion"], "ml-v1.1.0")
        finally:
            app.dependency_overrides.clear()

    def test_production_startup_requires_non_default_shared_secret(self) -> None:
        with self.assertRaises(RuntimeError):
            MlSettings(environment="production", shared_secret="").validate_for_startup()
        with self.assertRaises(RuntimeError):
            MlSettings(environment="production", shared_secret="dev-ml-shared-secret").validate_for_startup()
        MlSettings(environment="production", shared_secret="prod-ml-shared-secret-32-chars-ok").validate_for_startup()

    def test_model_bundle_recovers_from_version_mismatch_or_corrupt_pickle(self) -> None:
        from app.config import LazyModelBundle
        import json
        import sklearn

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            train_and_persist_all(tmp_dir)
            report = json.loads((tmp_dir / "eval_report.json").read_text(encoding="utf-8"))
            self.assertEqual(report["sklearnVersion"], sklearn.__version__)

            # Simulate incompatible pickle / stale sklearn version metadata
            report["sklearnVersion"] = "0.0.0-mismatch"
            (tmp_dir / "eval_report.json").write_text(json.dumps(report), encoding="utf-8")
            (tmp_dir / "isolation_forest.joblib").write_bytes(b"corrupt-pickle-bytes")

            bundle = LazyModelBundle(model_dir=tmp_dir)
            bundle.ensure_loaded()
            self.assertIsNotNone(bundle.isolation_forest)
            self.assertIsNotNone(bundle.one_class_svm)
            self.assertEqual(bundle.eval_report.get("sklearnVersion"), sklearn.__version__)
