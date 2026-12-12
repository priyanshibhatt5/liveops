from __future__ import annotations

from datetime import datetime, timezone
import httpx
from prometheus_client import CollectorRegistry, Counter, Gauge, generate_latest

from .config import ShopFlowSettings
from .simulator import ShopFlowSimulator


class ShopFlowTelemetryShipper:
    """Instrumentation (Prometheus + LiveOps REST/OTLP/Alertmanager HTTP) for ShopFlow."""

    def __init__(self, settings: ShopFlowSettings, sim: ShopFlowSimulator) -> None:
        self.settings = settings
        self.sim = sim
        self.registry = CollectorRegistry()
        self.prom_requests = Counter(
            "shopflow_http_requests_total",
            "Total requests handled by ShopFlow",
            ["component", "status"],
            registry=self.registry,
        )
        self.prom_latency = Gauge(
            "shopflow_http_request_latency_ms",
            "Observed request latency per component in ms",
            ["component"],
            registry=self.registry,
        )
        self.prom_error_rate = Gauge(
            "shopflow_http_error_rate_percent",
            "Observed 5xx error percentage per component",
            ["component"],
            registry=self.registry,
        )
        self.prom_db_pool = Gauge(
            "shopflow_db_pool_usage_percent",
            "Database connection pool utilization percentage",
            registry=self.registry,
        )
        self.prom_queue_depth = Gauge(
            "shopflow_queue_backlog_depth",
            "Pending background worker jobs",
            registry=self.registry,
        )
        self.last_ship_summary: dict = {"shippedCount": 0, "lastError": None}
        self._active_alert_fingerprints: dict[str, tuple[str, str, str]] = {}

    def record_http_observation(self, component: str, status_code: int) -> None:
        self.prom_requests.labels(component=component, status=str(status_code)).inc()
        self.refresh_prometheus_gauges()

    def refresh_prometheus_gauges(self) -> None:
        snap = self.sim.snapshot()
        for comp, data in snap["components"].items():
            self.prom_latency.labels(component=comp).set(data["latencyMs"])
            self.prom_error_rate.labels(component=comp).set(data["errorRatePct"])
        self.prom_db_pool.set(snap["database"]["usagePercent"])
        self.prom_queue_depth.set(snap["worker"]["queueDepth"])

    def render_prometheus_text(self) -> bytes:
        self.refresh_prometheus_gauges()
        return generate_latest(self.registry)

    def _resolve_service_id(self, component: str) -> str | None:
        if component in self.settings.service_ids:
            return self.settings.service_ids[component]
        if "default" in self.settings.service_ids:
            return self.settings.service_ids["default"]
        return next(iter(self.settings.service_ids.values()), None)

    def _resolve_service_key(self, component: str) -> str | None:
        if component in self.settings.service_keys:
            return self.settings.service_keys[component]
        if "default" in self.settings.service_keys:
            return self.settings.service_keys["default"]
        return next(iter(self.settings.service_keys.values()), None)

    async def push_telemetry_to_liveops(self, client: httpx.AsyncClient | None = None) -> dict:
        if not self.settings.liveops_api_key or not self.settings.service_ids:
            return {"skipped": True, "reason": "LiveOps API key or service_ids not configured"}

        self.refresh_prometheus_gauges()
        snap = self.sim.snapshot()
        now = datetime.now(timezone.utc).isoformat()
        metric_items: list[dict] = []

        for comp, stats in snap["components"].items():
            svc_id = self._resolve_service_id(comp)
            if not svc_id:
                continue
            metric_items.append({
                "serviceId": svc_id,
                "metricName": f"shopflow.{comp.replace('-', '_')}.latency_ms",
                "value": stats["latencyMs"],
                "unit": "ms",
                "labels": {"component": comp, "release": snap["releaseVersion"]},
                "recordedAt": now,
            })
            metric_items.append({
                "serviceId": svc_id,
                "metricName": f"shopflow.{comp.replace('-', '_')}.error_rate",
                "value": stats["errorRatePct"],
                "unit": "percent",
                "labels": {"component": comp, "release": snap["releaseVersion"]},
                "recordedAt": now,
            })

        db_svc = self._resolve_service_id("database")
        if db_svc:
            metric_items.append({
                "serviceId": db_svc,
                "metricName": "shopflow.database.pool_usage_pct",
                "value": snap["database"]["usagePercent"],
                "unit": "percent",
                "labels": {"component": "database"},
                "recordedAt": now,
            })

        worker_svc = self._resolve_service_id("background-worker")
        if worker_svc:
            metric_items.append({
                "serviceId": worker_svc,
                "metricName": "shopflow.worker.queue_depth",
                "value": float(snap["worker"]["queueDepth"]),
                "unit": "count",
                "labels": {"component": "background-worker"},
                "recordedAt": now,
            })

        drained_logs = self.sim.drain_logs()
        log_items = []
        for entry in drained_logs:
            svc_id = self._resolve_service_id(entry["component"])
            if not svc_id:
                continue
            log_items.append({
                "serviceId": svc_id,
                "level": entry["level"],
                "message": entry["message"],
                "traceId": entry["traceId"],
                "attributes": {"component": entry["component"], "release": snap["releaseVersion"]},
                "loggedAt": entry["loggedAt"],
            })

        headers = {"X-LiveOps-Key": self.settings.liveops_api_key}
        owns_client = client is None
        http = client or httpx.AsyncClient(timeout=4.0)
        try:
            metrics_status = 0
            logs_status = 0
            if metric_items:
                r_m = await http.post(
                    f"{self.settings.liveops_url}/api/v1/telemetry/metrics/batch",
                    headers=headers,
                    json={"items": metric_items},
                )
                metrics_status = r_m.status_code
            if log_items:
                r_l = await http.post(
                    f"{self.settings.liveops_url}/api/v1/telemetry/logs/batch",
                    headers=headers,
                    json={"items": log_items},
                )
                logs_status = r_l.status_code

            alert_events = await self._sync_fault_alerts(http, snap, now, headers)
            summary = {
                "skipped": False,
                "metricsSent": len(metric_items),
                "metricsStatus": metrics_status,
                "logsSent": len(log_items),
                "logsStatus": logs_status,
                "alertmanagerDispatches": alert_events,
            }
            self.last_ship_summary = {"shippedCount": self.last_ship_summary["shippedCount"] + 1, "lastError": None, **summary}
            return summary
        except Exception as ex:
            self.last_ship_summary["lastError"] = str(ex)
            return {"skipped": False, "error": str(ex)}
        finally:
            if owns_client:
                await http.aclose()

    async def _sync_fault_alerts(self, http: httpx.AsyncClient, snap: dict, now: str, headers: dict[str, str]) -> int:
        dispatches = 0
        # Resolve alerts whose fault has cleared
        current_faults = set(snap["activeFaults"])
        for fp, (comp, alert_name, starts_at) in list(self._active_alert_fingerprints.items()):
            if fp not in current_faults:
                svc_key = self._resolve_service_key(comp)
                if svc_key:
                    payload = {
                        "receiver": "shopflow-monitor",
                        "status": "resolved",
                        "version": "4",
                        "alerts": [{
                            "status": "resolved",
                            "fingerprint": f"shopflow-{fp}",
                            "startsAt": starts_at,
                            "endsAt": now,
                            "labels": {"alertname": alert_name, "severity": "critical", "service": comp},
                            "annotations": {"summary": f"{alert_name} cleared on {comp}"},
                        }],
                    }
                    await http.post(
                        f"{self.settings.liveops_url}/api/v1/webhooks/alertmanager/{svc_key}",
                        headers=headers,
                        json=payload,
                    )
                    dispatches += 1
                del self._active_alert_fingerprints[fp]

        # Fire Alertmanager webhook for critical active faults
        fault_map = {
            "db_pool_exhaustion": ("database", "ShopFlowDbPoolExhausted"),
            "payment_timeout": ("payment-service", "ShopFlowPaymentGatewayTimeout"),
            "retry_storm": ("payment-service", "ShopFlowRetryStormDetected"),
            "service_unavailable": ("order-service", "ShopFlowServiceUnavailable"),
            "queue_backlog": ("background-worker", "ShopFlowQueueBacklogHigh"),
        }
        for active in current_faults:
            key = active.split(":")[0]
            if key in fault_map and active not in self._active_alert_fingerprints:
                comp, alert_name = fault_map[key]
                svc_key = self._resolve_service_key(comp)
                if svc_key:
                    payload = {
                        "receiver": "shopflow-monitor",
                        "status": "firing",
                        "version": "4",
                        "alerts": [{
                            "status": "firing",
                            "fingerprint": f"shopflow-{active}",
                            "startsAt": now,
                            "endsAt": "0001-01-01T00:00:00Z",
                            "labels": {"alertname": alert_name, "severity": "critical", "service": comp},
                            "annotations": {"summary": f"ShopFlow detected {active} on {comp}"},
                        }],
                    }
                    await http.post(
                        f"{self.settings.liveops_url}/api/v1/webhooks/alertmanager/{svc_key}",
                        headers=headers,
                        json=payload,
                    )
                    self._active_alert_fingerprints[active] = (comp, alert_name, now)
                    dispatches += 1
        return dispatches
