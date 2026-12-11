from dataclasses import dataclass, field
import os


@dataclass
class ShopFlowSettings:
    host: str = os.getenv("SHOPFLOW_HOST", "127.0.0.1")
    port: int = int(os.getenv("SHOPFLOW_PORT", "8095"))
    liveops_url: str = os.getenv("LIVEOPS_URL", "http://127.0.0.1:8080").rstrip("/")
    liveops_api_key: str = os.getenv("LIVEOPS_API_KEY", "")
    allow_fault_injection: bool = os.getenv("SHOPFLOW_ALLOW_FAULT_INJECTION", "true").lower() == "true"
    auto_ship_interval_seconds: float = float(os.getenv("SHOPFLOW_SHIP_INTERVAL_SECONDS", "5"))
    release_version: str = os.getenv("SHOPFLOW_RELEASE_VERSION", "v1-stable")
    service_ids: dict[str, str] = field(default_factory=dict)
    service_keys: dict[str, str] = field(default_factory=dict)
