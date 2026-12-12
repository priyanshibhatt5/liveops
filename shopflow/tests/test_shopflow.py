import asyncio
import json
import sys
from pathlib import Path
import unittest

from fastapi.testclient import TestClient
import httpx

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.config import ShopFlowSettings
from app.main import create_app


class ShopFlowDemoTests(unittest.TestCase):
    def setUp(self) -> None:
        self.settings = ShopFlowSettings(
            liveops_url="http://liveops.test",
            liveops_api_key="lo_live_test_key_12345",
            allow_fault_injection=True,
            service_ids={
                "order-service": "11111111-1111-1111-1111-111111111111",
                "payment-service": "22222222-2222-2222-2222-222222222222",
                "inventory-service": "33333333-3333-3333-3333-333333333333",
                "database": "44444444-4444-4444-4444-444444444444",
                "background-worker": "55555555-5555-5555-5555-555555555555",
            },
            service_keys={
                "order-service": "svc_order",
                "payment-service": "svc_payment",
                "background-worker": "svc_worker",
                "database": "svc_db",
            },
        )
        self.app = create_app(custom_settings=self.settings, enable_background_loop=False)
        self.client = TestClient(self.app)

    def test_healthy_order_flow_and_prometheus_exposition(self) -> None:
        health = self.client.get("/health")
        self.assertEqual(200, health.status_code)
        self.assertTrue(health.json()["healthy"])

        for comp in ["order-service", "payment-service", "inventory-service", "database", "background-worker"]:
            comp_health = self.client.get(f"/components/{comp}/health")
            self.assertEqual(200, comp_health.status_code)

        order = self.client.post("/orders", json={"sku": "SKU-LAPTOP", "quantity": 2, "customerEmail": "dev@acme.io"})
        self.assertEqual(201, order.status_code)
        self.assertEqual("CONFIRMED", order.json()["status"])

        inv = self.client.get("/inventory").json()["stock"]
        self.assertEqual(118, inv["SKU-LAPTOP"])

        metrics = self.client.get("/metrics")
        self.assertEqual(200, metrics.status_code)
        self.assertIn("shopflow_http_requests_total", metrics.text)
        self.assertIn("shopflow_http_request_latency_ms", metrics.text)
        self.assertIn("shopflow_db_pool_usage_percent", metrics.text)
        self.assertIn("shopflow_queue_backlog_depth", metrics.text)

    def test_all_seven_controlled_faults_are_reversible(self) -> None:
        # 1. HTTP 500
        self.client.post("/faults/inject", json={"http_500_rate": 1.0})
        self.assertEqual(500, self.client.post("/orders", json={"sku": "SKU-LAPTOP", "quantity": 1}).status_code)
        self.client.post("/faults/reset", json={"faults": ["http_500"]})

        # 2. Payment timeout & 3. Latency
        self.client.post("/faults/inject", json={"payment_timeout": True, "latency_ms": 20})
        res_pay = self.client.post("/orders", json={"sku": "SKU-LAPTOP", "quantity": 1})
        self.assertEqual(504, res_pay.status_code)
        self.assertEqual(503, self.client.get("/components/payment-service/health").status_code)
        self.client.post("/faults/reset")

        # 4. DB pool exhaustion
        self.client.post("/faults/inject", json={"db_pool_exhaustion": True})
        self.assertEqual(503, self.client.get("/components/database/health").status_code)
        self.assertEqual(503, self.client.post("/orders", json={"sku": "SKU-LAPTOP", "quantity": 1}).status_code)
        self.client.post("/faults/reset")

        # 5. Service unavailability
        self.client.post("/faults/inject", json={"service_unavailable": True})
        self.assertEqual(503, self.client.get("/health").status_code)
        self.client.post("/faults/reset")

        # 6. Queue backlog
        self.client.post("/faults/inject", json={"queue_backlog": True})
        status = self.client.get("/status").json()
        self.assertGreaterEqual(status["worker"]["queueDepth"], 30)
        self.client.post("/faults/reset")

        # 7. Retry storm via release v2-bad-retry
        self.client.post("/faults/inject", json={"retry_storm": True, "release_version": "v2-bad-retry"})
        storm = self.client.post("/payments/charge")
        self.assertEqual(504, storm.status_code)
        self.assertEqual(5, storm.json()["retryAttempts"])

        # Full reset restores normal order handling and health
        reset = self.client.post("/faults/reset")
        self.assertEqual(200, reset.status_code)
        self.assertEqual([], reset.json()["activeFaults"])
        self.assertEqual(200, self.client.get("/health").status_code)
        self.assertEqual(201, self.client.post("/orders", json={"sku": "SKU-KEYBOARD", "quantity": 1}).status_code)

    def test_fault_injection_blocked_when_demo_flag_disabled(self) -> None:
        prod_guarded_app = create_app(
            custom_settings=ShopFlowSettings(allow_fault_injection=False),
            enable_background_loop=False,
        )
        guarded_client = TestClient(prod_guarded_app)
        resp = guarded_client.post("/faults/inject", json={"service_unavailable": True})
        self.assertEqual(403, resp.status_code)

    def test_fault_injection_forced_disabled_in_production_env(self) -> None:
        prod_app = create_app(
            custom_settings=ShopFlowSettings(environment="production", allow_fault_injection=True),
            enable_background_loop=False,
        )
        client = TestClient(prod_app)
        resp = client.post("/faults/inject", json={"payment_timeout": True})
        self.assertEqual(403, resp.status_code)

    def test_telemetry_shipper_sends_real_http_batches_and_alertmanager_lifecycle(self) -> None:
        captured: list[tuple[str, dict, dict]] = []

        def handler(request: httpx.Request) -> httpx.Response:
            captured.append((str(request.url), dict(request.headers), json.loads(request.content.decode())))
            return httpx.Response(202, json={"accepted": True})

        self.client.post("/orders", json={"sku": "SKU-LAPTOP", "quantity": 1})
        self.client.post("/faults/inject", json={"db_pool_exhaustion": True})

        async def run_ship() -> tuple[dict, dict]:
            transport = httpx.MockTransport(handler)
            async with httpx.AsyncClient(transport=transport) as mock_http:
                r1 = await self.app.state.shipper.push_telemetry_to_liveops(mock_http)
                self.client.post("/faults/reset")
                r2 = await self.app.state.shipper.push_telemetry_to_liveops(mock_http)
                return r1, r2

        ship1, ship2 = asyncio.run(run_ship())
        self.assertFalse(ship1["skipped"])
        self.assertGreater(ship1["metricsSent"], 0)
        self.assertEqual(1, ship1["alertmanagerDispatches"])
        self.assertEqual(1, ship2["alertmanagerDispatches"])

        urls = [item[0] for item in captured]
        self.assertTrue(any(u.endswith("/api/v1/telemetry/metrics/batch") for u in urls))
        self.assertTrue(any(u.endswith("/api/v1/telemetry/logs/batch") for u in urls))
        am_payloads = [item[2] for item in captured if "/api/v1/webhooks/alertmanager/" in item[0]]
        self.assertEqual(["firing", "resolved"], [p["status"] for p in am_payloads])
        for url, hdrs, _ in captured:
            if "/api/v1/telemetry/" in url or "/api/v1/webhooks/alertmanager/" in url:
                self.assertEqual("lo_live_test_key_12345", hdrs.get("x-liveops-key"))


if __name__ == "__main__":
    unittest.main()
