from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timezone
import random
import threading
import time
import uuid


VALID_FAULT_NAMES = {
    "latency_ms",
    "http_500_rate",
    "payment_timeout",
    "db_pool_exhaustion",
    "service_unavailable",
    "queue_backlog",
    "retry_storm",
}


@dataclass
class FaultState:
    latency_ms: int = 0
    http_500_rate: float = 0.0
    payment_timeout: bool = False
    db_pool_exhaustion: bool = False
    service_unavailable: bool = False
    queue_backlog: bool = False
    retry_storm: bool = False
    release_version: str = "v1-stable"

    def active_list(self) -> list[str]:
        active: list[str] = []
        if self.latency_ms > 0:
            active.append(f"latency:{self.latency_ms}ms")
        if self.http_500_rate > 0:
            active.append(f"http_500:{int(self.http_500_rate * 100)}%")
        if self.payment_timeout:
            active.append("payment_timeout")
        if self.db_pool_exhaustion:
            active.append("db_pool_exhaustion")
        if self.service_unavailable:
            active.append("service_unavailable")
        if self.queue_backlog:
            active.append("queue_backlog")
        if self.retry_storm:
            active.append("retry_storm")
        return active


class ShopFlowSimulator:
    """In-memory demonstration runtime for the 5 ShopFlow components with controlled faults."""

    def __init__(self, release_version: str = "v1-stable") -> None:
        self._lock = threading.Lock()
        self.faults = FaultState(release_version=release_version)
        self.inventory: dict[str, int] = {
            "SKU-LAPTOP": 120,
            "SKU-HEADPHONES": 250,
            "SKU-KEYBOARD": 300,
        }
        self.orders: list[dict] = []
        self.pending_jobs: list[dict] = []
        self.processed_jobs: int = 0
        self.worker_paused: bool = False
        self.worker_replicas: int = 1
        self.db_max_connections: int = 20
        self.db_active_connections: int = 2
        self.db_wait_queue: int = 0
        self.total_requests: int = 0
        self.total_errors: int = 0
        self.total_retries: int = 0
        self.component_latency_ms: dict[str, float] = {
            "order-service": 28.0,
            "payment-service": 42.0,
            "inventory-service": 18.0,
            "database": 8.0,
            "background-worker": 15.0,
        }
        self.component_error_rate: dict[str, float] = {
            "order-service": 0.0,
            "payment-service": 0.0,
            "inventory-service": 0.0,
            "database": 0.0,
            "background-worker": 0.0,
        }
        self.recent_logs: list[dict] = []
        self._rng = random.Random(42)

    def component_health(self, component: str) -> tuple[bool, int, dict]:
        with self._lock:
            f = self.faults
            pool_pct = self._db_pool_usage_unlocked()
            if f.service_unavailable:
                return False, 503, {"component": component, "status": "DOWN", "reason": "service_unavailable fault active"}
            if component == "database" and (f.db_pool_exhaustion or pool_pct >= 98.0):
                return False, 503, {"component": component, "status": "DOWN", "db_pool_pct": pool_pct, "reason": "DB pool exhausted"}
            if component == "payment-service" and (f.payment_timeout or f.retry_storm):
                return False, 503, {"component": component, "status": "DEGRADED", "reason": "Payment upstream failing"}
            if component == "background-worker" and f.queue_backlog and len(self.pending_jobs) >= 25:
                return False, 503, {"component": component, "status": "DEGRADED", "queue_depth": len(self.pending_jobs)}
            if f.http_500_rate >= 0.5:
                return False, 503, {"component": component, "status": "DEGRADED", "error_rate": f.http_500_rate}
            return True, 200, {
                "component": component,
                "status": "HEALTHY",
                "release_version": f.release_version,
                "db_pool_pct": pool_pct,
                "queue_depth": len(self.pending_jobs),
            }

    def inject_faults(
        self,
        *,
        latency_ms: int | None = None,
        http_500_rate: float | None = None,
        payment_timeout: bool | None = None,
        db_pool_exhaustion: bool | None = None,
        service_unavailable: bool | None = None,
        queue_backlog: bool | None = None,
        retry_storm: bool | None = None,
        release_version: str | None = None,
    ) -> dict:
        with self._lock:
            if latency_ms is not None:
                self.faults.latency_ms = max(0, min(10000, latency_ms))
            if http_500_rate is not None:
                self.faults.http_500_rate = max(0.0, min(1.0, http_500_rate))
            if payment_timeout is not None:
                self.faults.payment_timeout = payment_timeout
            if db_pool_exhaustion is not None:
                self.faults.db_pool_exhaustion = db_pool_exhaustion
                if db_pool_exhaustion:
                    self.db_active_connections = self.db_max_connections
                    self.db_wait_queue = 14
            if service_unavailable is not None:
                self.faults.service_unavailable = service_unavailable
            if queue_backlog is not None:
                self.faults.queue_backlog = queue_backlog
                if queue_backlog:
                    for idx in range(30):
                        self.pending_jobs.append({"jobId": str(uuid.uuid4())[:8], "type": "ORDER_FULFILLMENT", "seq": idx})
            if retry_storm is not None:
                self.faults.retry_storm = retry_storm
                if retry_storm:
                    self.db_active_connections = self.db_max_connections - 1
                    self.db_wait_queue = 9
            if release_version is not None and release_version.strip():
                self.faults.release_version = release_version.strip()
                if self.faults.release_version == "v2-bad-retry":
                    self.faults.retry_storm = True

            self._append_log_unlocked(
                "background-worker" if queue_backlog else "payment-service",
                "WARN",
                f"Fault profile updated: active={self.faults.active_list() or ['none']}, release={self.faults.release_version}",
                None,
            )
            return self.snapshot_unlocked()

    def reset_faults(self, fault_names: list[str] | None = None) -> tuple[list[str], dict]:
        with self._lock:
            cleared = list(self.faults.active_list())
            targets = set(fault_names) if fault_names else VALID_FAULT_NAMES
            if "latency_ms" in targets or "latency" in targets:
                self.faults.latency_ms = 0
            if "http_500_rate" in targets or "http_500" in targets:
                self.faults.http_500_rate = 0.0
            if "payment_timeout" in targets:
                self.faults.payment_timeout = False
            if "db_pool_exhaustion" in targets:
                self.faults.db_pool_exhaustion = False
            if "service_unavailable" in targets:
                self.faults.service_unavailable = False
            if "queue_backlog" in targets:
                self.faults.queue_backlog = False
                self.pending_jobs = self.pending_jobs[:2]
            if "retry_storm" in targets:
                self.faults.retry_storm = False
                if self.faults.release_version == "v2-bad-retry":
                    self.faults.release_version = "v3-fixed-retry"

            if not self.faults.db_pool_exhaustion and not self.faults.retry_storm:
                self.db_active_connections = 2
                self.db_wait_queue = 0

            self.component_latency_ms = {
                "order-service": 26.0,
                "payment-service": 40.0,
                "inventory-service": 17.0,
                "database": 8.0,
                "background-worker": 14.0,
            }
            self.component_error_rate = {k: 0.0 for k in self.component_error_rate}
            self._append_log_unlocked("order-service", "INFO", f"Faults reset (cleared={cleared})", None)
            return cleared, self.snapshot_unlocked()

    def place_order(self, sku: str, quantity: int, customer_email: str, *, simulate_sleep: bool = True) -> tuple[int, dict]:
        trace_id = uuid.uuid4().hex[:16]
        with self._lock:
            f = self.faults
            self.total_requests += 1
            if f.service_unavailable:
                self.total_errors += 1
                self.component_error_rate["order-service"] = 100.0
                self._append_log_unlocked("order-service", "FATAL", "Order service unavailable (503)", trace_id)
                return 503, {"error": "Order service temporarily unavailable", "traceId": trace_id}

            injected_delay = min(f.latency_ms, 800) if simulate_sleep else f.latency_ms
        if simulate_sleep and injected_delay > 0:
            time.sleep(injected_delay / 1000.0)

        with self._lock:
            f = self.faults
            # Check DB pool availability
            if f.db_pool_exhaustion or self.db_active_connections >= self.db_max_connections:
                self.db_active_connections = self.db_max_connections
                self.db_wait_queue += 1
                self.total_errors += 1
                self.component_latency_ms["database"] = 2500.0 + f.latency_ms
                self.component_latency_ms["order-service"] = 2600.0 + f.latency_ms
                self.component_error_rate["database"] = 100.0
                self.component_error_rate["order-service"] = 100.0
                self._append_log_unlocked(
                    "database",
                    "ERROR",
                    f"Database connection pool exhausted (active={self.db_active_connections}/{self.db_max_connections}, wait={self.db_wait_queue})",
                    trace_id,
                )
                return 503, {"error": "Database connection pool exhausted", "traceId": trace_id}

            # 1. Inventory reservation
            inv_latency = round(14.0 + self._rng.uniform(2.0, 9.0) + f.latency_ms * 0.4, 2)
            self.component_latency_ms["inventory-service"] = inv_latency
            if self.inventory.get(sku, 0) < quantity:
                self._append_log_unlocked("inventory-service", "WARN", f"Insufficient inventory for {sku}", trace_id)
                return 409, {"error": f"Insufficient inventory for {sku}", "traceId": trace_id}

            # 2. Random HTTP 500 injection
            if f.http_500_rate > 0 and self._rng.random() < f.http_500_rate:
                self.total_errors += 1
                self.component_error_rate["order-service"] = round(f.http_500_rate * 100.0, 2)
                self.component_latency_ms["order-service"] = round(45.0 + f.latency_ms, 2)
                self._append_log_unlocked("order-service", "ERROR", "Simulated HTTP 500 internal error on checkout", trace_id)
                return 500, {"error": "Internal Server Error (injected fault)", "traceId": trace_id}

            # 3. Payment charge & retry logic
            attempts = 5 if (f.retry_storm or f.release_version == "v2-bad-retry") else 1
            if f.payment_timeout or f.retry_storm or f.release_version == "v2-bad-retry":
                retries_used = attempts
                self.total_retries += retries_used
                if retries_used > 1:
                    self.db_active_connections = min(self.db_max_connections, self.db_active_connections + retries_used)
                self.total_errors += 1
                pay_latency = round(1800.0 + retries_used * 320.0 + f.latency_ms, 2)
                self.component_latency_ms["payment-service"] = pay_latency
                self.component_latency_ms["order-service"] = round(pay_latency + inv_latency, 2)
                self.component_latency_ms["database"] = round(45.0 + retries_used * 40.0, 2)
                self.component_error_rate["payment-service"] = 100.0
                self.component_error_rate["order-service"] = max(25.0, round(100.0 * self.total_errors / max(1, self.total_requests), 2))
                self._append_log_unlocked(
                    "payment-service",
                    "ERROR",
                    f"Payment gateway timeout after {retries_used} retry attempt(s) [release={f.release_version}]",
                    trace_id,
                )
                return 504, {
                    "error": "Payment gateway timeout",
                    "retryAttempts": retries_used,
                    "dbPoolUsagePct": self._db_pool_usage_unlocked(),
                    "traceId": trace_id,
                }

            # Normal healthy order path
            self.inventory[sku] -= quantity
            order_id = "ord_" + uuid.uuid4().hex[:10]
            pay_latency = round(34.0 + self._rng.uniform(4.0, 18.0) + f.latency_ms, 2)
            db_latency = round(6.0 + self._rng.uniform(1.0, 5.0), 2)
            order_latency = round(inv_latency + pay_latency + db_latency, 2)

            self.component_latency_ms["payment-service"] = pay_latency
            self.component_latency_ms["database"] = db_latency
            self.component_latency_ms["order-service"] = order_latency
            for k in self.component_error_rate:
                self.component_error_rate[k] = 0.0
            self.db_active_connections = max(2, min(6, len(self.pending_jobs) // 3 + 2))

            order = {
                "orderId": order_id,
                "sku": sku,
                "quantity": quantity,
                "customerEmail": customer_email,
                "status": "CONFIRMED",
                "releaseVersion": f.release_version,
                "traceId": trace_id,
                "latencyMs": order_latency,
                "createdAt": datetime.now(timezone.utc).isoformat(),
            }
            self.orders.append(order)
            if len(self.orders) > 100:
                self.orders = self.orders[-100:]
            self.pending_jobs.append({"jobId": str(uuid.uuid4())[:8], "orderId": order_id, "type": "ORDER_FULFILLMENT"})
            self._drain_worker_unlocked()
            self._append_log_unlocked("order-service", "INFO", f"Order {order_id} confirmed ({sku} x{quantity})", trace_id)
            return 201, order

    def tick_background_worker(self) -> dict:
        with self._lock:
            self._drain_worker_unlocked()
            return self.snapshot_unlocked()

    def _drain_worker_unlocked(self) -> None:
        if self.worker_paused:
            return
        if self.faults.queue_backlog or self.faults.service_unavailable:
            self.component_latency_ms["background-worker"] = 1200.0
            self.pending_jobs.append({"jobId": str(uuid.uuid4())[:8], "type": "BACKLOG_RETRY"})
            if len(self.pending_jobs) > 500:
                self.pending_jobs = self.pending_jobs[-500:]
            return
        drain_cap = max(1, 5 * self.worker_replicas)
        drained = min(drain_cap, len(self.pending_jobs))
        if drained > 0:
            self.pending_jobs = self.pending_jobs[drained:]
            self.processed_jobs += drained
        self.component_latency_ms["background-worker"] = round(12.0 + len(self.pending_jobs) * 2.0, 2)

    def _db_pool_usage_unlocked(self) -> float:
        return round((self.db_active_connections / max(1, self.db_max_connections)) * 100.0, 2)

    def _append_log_unlocked(self, component: str, level: str, message: str, trace_id: str | None) -> None:
        self.recent_logs.append({
            "component": component,
            "level": level,
            "message": message,
            "traceId": trace_id or uuid.uuid4().hex[:16],
            "loggedAt": datetime.now(timezone.utc).isoformat(),
        })
        if len(self.recent_logs) > 80:
            self.recent_logs = self.recent_logs[-80:]

    def drain_logs(self) -> list[dict]:
        with self._lock:
            logs = list(self.recent_logs)
            self.recent_logs.clear()
            return logs

    def snapshot_unlocked(self) -> dict:
        return {
            "releaseVersion": self.faults.release_version,
            "activeFaults": self.faults.active_list(),
            "faultState": {
                "latency_ms": self.faults.latency_ms,
                "http_500_rate": self.faults.http_500_rate,
                "payment_timeout": self.faults.payment_timeout,
                "db_pool_exhaustion": self.faults.db_pool_exhaustion,
                "service_unavailable": self.faults.service_unavailable,
                "queue_backlog": self.faults.queue_backlog,
                "retry_storm": self.faults.retry_storm,
            },
            "components": {
                name: {
                    "latencyMs": self.component_latency_ms[name],
                    "errorRatePct": self.component_error_rate[name],
                }
                for name in self.component_latency_ms
            },
            "database": {
                "activeConnections": self.db_active_connections,
                "maxConnections": self.db_max_connections,
                "usagePercent": self._db_pool_usage_unlocked(),
                "waitQueue": self.db_wait_queue,
            },
            "worker": {
                "queueDepth": len(self.pending_jobs),
                "processedJobs": self.processed_jobs,
                "paused": self.worker_paused,
                "replicas": self.worker_replicas,
            },
            "totals": {
                "requests": self.total_requests,
                "errors": self.total_errors,
                "retries": self.total_retries,
                "ordersConfirmed": len(self.orders),
            },
        }

    def snapshot(self) -> dict:
        with self._lock:
            return self.snapshot_unlocked()

    def execute_remediation(self, action: str, component: str = "order-service", params: dict | None = None) -> dict:
        params = params or {}
        with self._lock:
            if action == "DIAGNOSTIC_HEALTH_CHECK":
                msg = f"Diagnostic probe completed for {component}"
                self._append_log_unlocked(component, "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "RESTART_DEMO_SERVICE":
                prev_faults = self.faults.active_list()
                self.faults.latency_ms = 0
                self.faults.http_500_rate = 0.0
                self.faults.payment_timeout = False
                self.faults.db_pool_exhaustion = False
                self.faults.service_unavailable = False
                self.db_active_connections = 2
                self.db_wait_queue = 0
                if component in self.component_latency_ms:
                    self.component_latency_ms[component] = 28.0
                    self.component_error_rate[component] = 0.0
                msg = f"Restarted demo component {component} and cleared transient faults {prev_faults}"
                self._append_log_unlocked(component, "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {"previousActiveFaults": prev_faults, "targetComponent": component},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "PAUSE_CONTROLLED_WORKER":
                prev_paused = self.worker_paused
                self.worker_paused = True
                msg = "Controlled background-worker paused cleanly"
                self._append_log_unlocked("background-worker", "WARN", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {"previousPaused": prev_paused, "action": "RESUME_WORKER"},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "RESUME_WORKER":
                self.worker_paused = False
                self._drain_worker_unlocked()
                msg = "Controlled background-worker resumed"
                self._append_log_unlocked("background-worker", "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "CLEAR_CONTROLLED_TEST_QUEUE":
                max_items = int(params.get("maxItemsToDrain", 500) or 500)
                max_items = max(1, min(500, max_items))
                before_len = len(self.pending_jobs)
                drained = min(max_items, before_len)
                self.pending_jobs = self.pending_jobs[drained:]
                self.processed_jobs += drained
                self.faults.queue_backlog = False
                self.component_latency_ms["background-worker"] = round(12.0 + len(self.pending_jobs) * 2.0, 2)
                self.component_error_rate["background-worker"] = 0.0
                msg = f"Cleared {drained} test queue job(s); remaining={len(self.pending_jobs)}"
                self._append_log_unlocked("background-worker", "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {"drainedJobs": drained},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "SCALE_DEMO_WORKER":
                target = int(params.get("targetReplicas", 2) or 2)
                if target < 1 or target > 10:
                    raise ValueError("targetReplicas must be between 1 and 10")
                prev_replicas = self.worker_replicas
                self.worker_replicas = target
                self._drain_worker_unlocked()
                msg = f"Scaled background-worker replicas {prev_replicas} -> {target}"
                self._append_log_unlocked("background-worker", "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {"previousReplicas": prev_replicas, "targetReplicas": prev_replicas},
                    "snapshot": self.snapshot_unlocked(),
                }

            if action == "SIMULATED_ROLLBACK":
                target_rel = str(params.get("targetReleaseVersion", "v1-stable") or "v1-stable").strip()[:40]
                prev_rel = self.faults.release_version
                self.faults.release_version = target_rel
                self.faults.retry_storm = False
                self.faults.payment_timeout = False
                self.faults.http_500_rate = 0.0
                self.db_active_connections = 2
                for k in self.component_error_rate:
                    self.component_error_rate[k] = 0.0
                msg = f"Simulated release rollback {prev_rel} -> {target_rel}"
                self._append_log_unlocked(component, "INFO", msg, None)
                return {
                    "commandSucceeded": True,
                    "action": action,
                    "message": msg,
                    "rollbackState": {"previousReleaseVersion": prev_rel, "targetReleaseVersion": prev_rel},
                    "snapshot": self.snapshot_unlocked(),
                }

            raise ValueError(f"Unsupported non-allowlisted remediation action: {action}")
