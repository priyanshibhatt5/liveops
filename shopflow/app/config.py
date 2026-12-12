from dataclasses import dataclass, field
import os


def _resolve_fault_flag(environment: str) -> bool:
    env_norm = environment.strip().lower()
    if env_norm in {"prod", "production"}:
        return False
    raw = os.getenv("SHOPFLOW_ALLOW_FAULT_INJECTION")
    if raw is not None:
        return raw.strip().lower() == "true"
    return env_norm in {"local", "demo", "staging", "test"}


@dataclass
class ShopFlowSettings:
    environment: str = os.getenv("SHOPFLOW_ENV", "local")
    host: str = os.getenv("SHOPFLOW_HOST", "127.0.0.1")
    port: int = int(os.getenv("SHOPFLOW_PORT", "8095"))
    liveops_url: str = os.getenv("LIVEOPS_URL", "http://127.0.0.1:8080").rstrip("/")
    liveops_api_key: str = os.getenv("LIVEOPS_API_KEY", "")
    allow_fault_injection: bool | None = None
    auto_ship_interval_seconds: float = float(os.getenv("SHOPFLOW_SHIP_INTERVAL_SECONDS", "5"))
    release_version: str = os.getenv("SHOPFLOW_RELEASE_VERSION", "v1-stable")
    service_ids: dict[str, str] = field(default_factory=dict)
    service_keys: dict[str, str] = field(default_factory=dict)

    def __post_init__(self) -> None:
        if self.environment.strip().lower() in {"prod", "production"}:
            self.allow_fault_injection = False
        elif self.allow_fault_injection is None:
            self.allow_fault_injection = _resolve_fault_flag(self.environment)
