from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
from fastapi import FastAPI, HTTPException, Response
from pydantic import BaseModel, Field

from .config import ShopFlowSettings
from .simulator import ShopFlowSimulator
from .telemetry_shipper import ShopFlowTelemetryShipper


class PlaceOrderRequest(BaseModel):
    sku: str = Field(default="SKU-LAPTOP", min_length=1, max_length=64)
    quantity: int = Field(default=1, ge=1, le=50)
    customerEmail: str = Field(default="buyer@shopflow.demo", min_length=3, max_length=120)


class InjectFaultRequest(BaseModel):
    latency_ms: int | None = Field(default=None, ge=0, le=10000)
    http_500_rate: float | None = Field(default=None, ge=0.0, le=1.0)
    payment_timeout: bool | None = None
    db_pool_exhaustion: bool | None = None
    service_unavailable: bool | None = None
    queue_backlog: bool | None = None
    retry_storm: bool | None = None
    release_version: str | None = Field(default=None, max_length=64)


class ResetFaultRequest(BaseModel):
    faults: list[str] | None = None


class ConfigureLiveOpsRequest(BaseModel):
    liveops_url: str = Field(min_length=5, max_length=300)
    api_key: str = Field(min_length=10, max_length=300)
    service_ids: dict[str, str] = Field(default_factory=dict)
    service_keys: dict[str, str] = Field(default_factory=dict)


class RemediationExecuteRequest(BaseModel):
    action: str = Field(min_length=3, max_length=64)
    component: str = Field(default="order-service", max_length=64)
    parameters: dict = Field(default_factory=dict)


def create_app(custom_settings: ShopFlowSettings | None = None, enable_background_loop: bool = True) -> FastAPI:
    settings = custom_settings or ShopFlowSettings()
    sim = ShopFlowSimulator(release_version=settings.release_version)
    shipper = ShopFlowTelemetryShipper(settings, sim)

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        stop_event = asyncio.Event()

        async def _telemetry_loop() -> None:
            while not stop_event.is_set():
                try:
                    await asyncio.sleep(max(1.0, settings.auto_ship_interval_seconds))
                except asyncio.CancelledError:
                    break
                if settings.liveops_api_key and settings.service_ids:
                    sim.place_order("SKU-LAPTOP", 1, "synthetic@shopflow.demo", simulate_sleep=False)
                    await shipper.push_telemetry_to_liveops()

        task = asyncio.create_task(_telemetry_loop()) if enable_background_loop else None
        try:
            yield
        finally:
            stop_event.set()
            if task is not None:
                task.cancel()

    app = FastAPI(
        title="ShopFlow E-Commerce Simulator",
        version="1.0.0",
        description="Lightweight demonstration target system monitored by LiveOps via HTTP APIs & Prometheus.",
        lifespan=lifespan,
    )
    app.state.settings = settings
    app.state.simulator = sim
    app.state.shipper = shipper

    @app.get("/health")
    def health(response: Response) -> dict:
        healthy, status_code, body = sim.component_health("order-service")
        response.status_code = status_code
        return {"healthy": healthy, **body}

    @app.get("/components/{component}/health")
    def component_health(component: str, response: Response) -> dict:
        valid = {"order-service", "payment-service", "inventory-service", "database", "background-worker"}
        if component not in valid:
            raise HTTPException(status_code=404, detail=f"Unknown ShopFlow component: {component}")
        healthy, status_code, body = sim.component_health(component)
        response.status_code = status_code
        return {"healthy": healthy, **body}

    @app.get("/status")
    def status() -> dict:
        snap = sim.snapshot()
        snap["liveops"] = {
            "configured": bool(settings.liveops_api_key and settings.service_ids),
            "url": settings.liveops_url,
            "mappedServices": list(settings.service_ids.keys()),
            "lastShip": shipper.last_ship_summary,
        }
        return snap

    @app.get("/inventory")
    def inventory() -> dict:
        return {"stock": dict(sim.inventory)}

    @app.get("/orders")
    def list_orders() -> list[dict]:
        return list(reversed(sim.orders[-25:]))

    @app.post("/orders")
    def create_order(req: PlaceOrderRequest, response: Response) -> dict:
        status_code, body = sim.place_order(req.sku, req.quantity, req.customerEmail, simulate_sleep=True)
        shipper.record_http_observation("order-service", status_code)
        response.status_code = status_code
        return body

    @app.post("/payments/charge")
    def charge_payment(response: Response) -> dict:
        status_code, body = sim.place_order("SKU-HEADPHONES", 1, "pay-probe@shopflow.demo", simulate_sleep=True)
        shipper.record_http_observation("payment-service", status_code)
        response.status_code = status_code
        return body

    @app.get("/metrics")
    def prometheus_metrics() -> Response:
        return Response(content=shipper.render_prometheus_text(), media_type="text/plain; version=0.0.4; charset=utf-8")

    @app.get("/faults")
    def get_faults() -> dict:
        snap = sim.snapshot()
        return {
            "allowFaultInjection": settings.allow_fault_injection,
            "activeFaults": snap["activeFaults"],
            "faultState": snap["faultState"],
            "releaseVersion": snap["releaseVersion"],
        }

    @app.post("/faults/inject")
    def inject_faults(req: InjectFaultRequest) -> dict:
        if not settings.allow_fault_injection:
            raise HTTPException(status_code=403, detail="Fault injection disabled outside demo environment")
        return sim.inject_faults(
            latency_ms=req.latency_ms,
            http_500_rate=req.http_500_rate,
            payment_timeout=req.payment_timeout,
            db_pool_exhaustion=req.db_pool_exhaustion,
            service_unavailable=req.service_unavailable,
            queue_backlog=req.queue_backlog,
            retry_storm=req.retry_storm,
            release_version=req.release_version,
        )

    @app.post("/faults/reset")
    def reset_faults(req: ResetFaultRequest | None = None) -> dict:
        cleared, snap = sim.reset_faults(req.faults if req else None)
        return {"cleared": cleared, **snap}

    @app.post("/remediation/execute")
    def execute_remediation(req: RemediationExecuteRequest) -> dict:
        if not settings.allow_fault_injection:
            raise HTTPException(status_code=403, detail="Demo remediation endpoints disabled outside demo mode")
        try:
            return sim.execute_remediation(req.action, req.component, req.parameters)
        except ValueError as ex:
            raise HTTPException(status_code=400, detail=str(ex))

    @app.post("/telemetry/configure")
    def configure_liveops(req: ConfigureLiveOpsRequest) -> dict:
        settings.liveops_url = req.liveops_url.rstrip("/")
        settings.liveops_api_key = req.api_key.strip()
        settings.service_ids = dict(req.service_ids)
        settings.service_keys = dict(req.service_keys)
        return {
            "configured": True,
            "liveopsUrl": settings.liveops_url,
            "mappedServices": list(settings.service_ids.keys()),
        }

    @app.post("/telemetry/push-now")
    async def push_now(orders_to_simulate: int = 3) -> dict:
        count = max(0, min(20, orders_to_simulate))
        for _ in range(count):
            sim.place_order("SKU-LAPTOP", 1, "load@shopflow.demo", simulate_sleep=False)
        sim.tick_background_worker()
        return await shipper.push_telemetry_to_liveops()

    return app


app = create_app()
