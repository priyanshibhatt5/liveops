from __future__ import annotations

import importlib.util
from pathlib import Path
import random
import sys
import numpy as np

# Reuse the standalone ShopFlow simulator cleanly without colliding on top-level `app` package
SHOPFLOW_SIM_PATH = Path(__file__).resolve().parents[3] / "shopflow" / "app" / "simulator.py"
_spec = importlib.util.spec_from_file_location("shopflow_simulator", SHOPFLOW_SIM_PATH)
assert _spec is not None and _spec.loader is not None, f"ShopFlow simulator missing at {SHOPFLOW_SIM_PATH}"
_sim_module = importlib.util.module_from_spec(_spec)
sys.modules["shopflow_simulator"] = _sim_module
_spec.loader.exec_module(_sim_module)
ShopFlowSimulator = _sim_module.ShopFlowSimulator


INCIDENT_TEXT_TEMPLATES = [
    "payment-service payment gateway timeout after 5 retry attempts db_pool_exhaustion v2-bad-retry",
    "database connection pool exhausted active connections 20 max 20 timeout acquiring connection",
    "order-service http 500 internal server error on checkout elevated response latency",
    "background-worker queue backlog high pending fulfillment jobs stalled drain rate",
    "inventory-service response latency spike upstream downstream degradation",
    "service unavailable 503 health probe failure failing readiness endpoint",
]


def generate_shopflow_anomaly_episodes(num_episodes: int = 60, steps_per_episode: int = 24, seed: int = 42) -> dict:
    """
    Executes isolated ShopFlowSimulator episodes (normal vs controlled fault injections).
    Assigns strict `episode_ids` so GroupShuffleSplit prevents data leakage across episodes.
    """
    rng = random.Random(seed)
    features: list[list[float]] = []
    labels: list[int] = []
    episode_ids: list[int] = []
    row_profiles: list[str] = []

    fault_profiles = [
        ("healthy", {}),
        ("latency_spike", {"latency_ms": 650}),
        ("payment_timeout", {"payment_timeout": True}),
        ("retry_storm", {"retry_storm": True, "release_version": "v2-bad-retry"}),
        ("db_pool_exhaustion", {"db_pool_exhaustion": True}),
        ("queue_backlog", {"queue_backlog": True}),
        ("http_500", {"http_500_rate": 1.0}),
    ]

    for ep_idx in range(num_episodes):
        sim = ShopFlowSimulator(release_version="v1-stable")
        if ep_idx < int(num_episodes * 0.5):
            profile_name, fault_kwargs = fault_profiles[0]
        else:
            profile_name, fault_kwargs = fault_profiles[1 + (ep_idx % (len(fault_profiles) - 1))]

        fault_start = steps_per_episode // 2
        for step in range(steps_per_episode):
            is_fault_step = profile_name != "healthy" and step >= fault_start
            if profile_name != "healthy" and step == fault_start:
                sim.inject_faults(**fault_kwargs)

            sim.place_order("SKU-LAPTOP", 1, "train@shopflow.demo", simulate_sleep=False)
            sim.tick_background_worker()
            snap = sim.snapshot()

            # Multi-feature vector: [order_latency_ms, payment_latency_ms, order_error_pct, db_pool_pct, queue_depth]
            pay_lat = snap["components"]["payment-service"]["latencyMs"] + rng.uniform(-3.0, 3.0)
            ord_lat = snap["components"]["order-service"]["latencyMs"] + rng.uniform(-3.0, 3.0)
            err_pct = max(
                snap["components"]["order-service"]["errorRatePct"],
                snap["components"]["payment-service"]["errorRatePct"],
                snap["components"]["database"]["errorRatePct"],
            )
            pool_pct = snap["database"]["usagePercent"]
            queue_depth = float(snap["worker"]["queueDepth"])

            features.append([ord_lat, pay_lat, err_pct, pool_pct, queue_depth])
            labels.append(1 if is_fault_step else 0)
            episode_ids.append(ep_idx)
            row_profiles.append(profile_name if is_fault_step else "healthy")

    return {
        "X": np.array(features, dtype=np.float64),
        "y": np.array(labels, dtype=np.int32),
        "episodes": np.array(episode_ids, dtype=np.int32),
        "profiles": np.array(row_profiles),
        "datasetVersion": "shopflow-sim-episodes-v1",
        "seed": seed,
        "feature_names": [
            "order_latency_ms",
            "payment_latency_ms",
            "error_rate_pct",
            "db_pool_usage_pct",
            "worker_queue_depth",
        ],
    }


def generate_recurrence_episodes(num_samples: int = 180, seed: int = 42) -> dict:
    """
    Generates synthetic episode-level recurrence records grounded in ShopFlow scenarios
    (e.g., unresolved retry/config flaws + high breach counts vs clean resolved recoveries).
    """
    rng = random.Random(seed)
    X: list[list[float]] = []
    y: list[int] = []
    episodes: list[int] = []

    for i in range(num_samples):
        past_incidents = rng.randint(1, 10)
        resolved_ratio = rng.uniform(0.3, 1.0)
        mttr_minutes = rng.uniform(5.0, 140.0)
        sla_breaches = rng.randint(0, max(1, past_incidents // 2))
        reopens = rng.randint(0, 3)
        config_changes = rng.randint(0, 4)
        anomalies_24h = rng.randint(0, 6)

        risk_signal = (
            0.35 * min(1.0, past_incidents / 8.0)
            + 0.25 * min(1.0, reopens / 2.0)
            + 0.20 * min(1.0, config_changes / 3.0)
            + 0.15 * min(1.0, anomalies_24h / 5.0)
            + 0.15 * (1.0 - resolved_ratio)
            + 0.10 * min(1.0, sla_breaches / 4.0)
        ) + rng.gauss(0.0, 0.08)

        recurred = 1 if risk_signal >= 0.58 else 0
        X.append([
            float(past_incidents),
            resolved_ratio,
            mttr_minutes,
            float(sla_breaches),
            float(reopens),
            float(config_changes),
            float(anomalies_24h),
        ])
        y.append(recurred)
        episodes.append(i)

    return {
        "X": np.array(X, dtype=np.float64),
        "y": np.array(y, dtype=np.int32),
        "episodes": np.array(episodes, dtype=np.int32),
        "feature_names": [
            "past_incident_count_30d",
            "resolved_ratio_30d",
            "mean_time_to_resolve_min",
            "sla_breached_count",
            "reopened_count",
            "recent_config_changes",
            "anomaly_count_24h",
        ],
    }
