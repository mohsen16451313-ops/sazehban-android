from __future__ import annotations

import json
import os
from dataclasses import dataclass
from functools import lru_cache
from typing import Any
from urllib.parse import urlparse


@dataclass(frozen=True)
class ProviderConfig:
    provider_key: str
    base_url: str
    model: str
    api_key_env: str
    priority: int
    tasks: tuple[str, ...]
    input_cost_minor_per_1k: int
    output_cost_minor_per_1k: int
    enabled: bool = True


@dataclass(frozen=True)
class Settings:
    database_url: str | None
    jwt_secret: str | None
    bootstrap_token: str | None
    jwt_issuer: str
    jwt_audience: str
    jwt_ttl_minutes: int
    max_request_cost_minor: int
    max_output_tokens: int
    worker_poll_seconds: float
    worker_max_attempts: int
    external_ai_enabled: bool
    providers: tuple[ProviderConfig, ...]


def _provider_configs(raw: str) -> tuple[ProviderConfig, ...]:
    if not raw.strip():
        return ()
    try:
        values: Any = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise ValueError("SAZEHBAN_AI_PROVIDERS must be valid JSON") from exc
    if not isinstance(values, list):
        raise ValueError("SAZEHBAN_AI_PROVIDERS must be a JSON array")
    result: list[ProviderConfig] = []
    seen: set[str] = set()
    for item in values:
        if not isinstance(item, dict):
            raise ValueError("Each provider config must be an object")
        key = str(item.get("provider_key", "")).strip()
        base_url = str(item.get("base_url", "")).strip().rstrip("/")
        model = str(item.get("model", "")).strip()
        api_key_env = str(item.get("api_key_env", "")).strip()
        if not all((key, base_url, model, api_key_env)) or key in seen:
            raise ValueError("Provider key, base_url, model and unique api_key_env are required")
        parsed_url = urlparse(base_url)
        if parsed_url.scheme != "https" and parsed_url.hostname not in {"localhost", "127.0.0.1"}:
            raise ValueError("Provider base_url must use HTTPS except for local development")
        if parsed_url.username or parsed_url.password:
            raise ValueError("Provider credentials must not be embedded in base_url")
        tasks = tuple(str(t) for t in item.get("tasks", ["text"]))
        if not tasks or any(t not in {"text", "code"} for t in tasks):
            raise ValueError("This MVP enables only text and code provider tasks")
        priority = int(item.get("priority", 100))
        input_price = int(item.get("input_cost_minor_per_1k", 0))
        output_price = int(item.get("output_cost_minor_per_1k", 0))
        if min(priority, input_price, output_price) < 0:
            raise ValueError("Provider priority and prices cannot be negative")
        result.append(ProviderConfig(
            provider_key=key, base_url=base_url, model=model,
            api_key_env=api_key_env, priority=priority, tasks=tasks,
            input_cost_minor_per_1k=input_price,
            output_cost_minor_per_1k=output_price,
            enabled=bool(item.get("enabled", True)),
        ))
        seen.add(key)
    return tuple(result)


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    jwt_secret = os.getenv("SAZEHBAN_JWT_SECRET") or None
    if jwt_secret and len(jwt_secret.encode("utf-8")) < 32:
        raise ValueError("SAZEHBAN_JWT_SECRET must contain at least 32 bytes")
    return Settings(
        database_url=os.getenv("DATABASE_URL") or None,
        jwt_secret=jwt_secret,
        bootstrap_token=os.getenv("SAZEHBAN_BOOTSTRAP_TOKEN") or None,
        jwt_issuer=os.getenv("SAZEHBAN_JWT_ISSUER", "sazehban"),
        jwt_audience=os.getenv("SAZEHBAN_JWT_AUDIENCE", "sazehban-android"),
        jwt_ttl_minutes=max(5, min(1440, int(os.getenv("SAZEHBAN_JWT_TTL_MINUTES", "60")))),
        max_request_cost_minor=max(1, int(os.getenv("SAZEHBAN_MAX_REQUEST_COST_MINOR", "100"))),
        max_output_tokens=max(128, min(32768, int(os.getenv("SAZEHBAN_MAX_OUTPUT_TOKENS", "4096")))),
        worker_poll_seconds=max(0.25, min(30.0, float(os.getenv("SAZEHBAN_WORKER_POLL_SECONDS", "1.0")))),
        worker_max_attempts=max(1, min(10, int(os.getenv("SAZEHBAN_WORKER_MAX_ATTEMPTS", "3")))),
        external_ai_enabled=os.getenv("SAZEHBAN_EXTERNAL_AI_ENABLED", "false").lower() == "true",
        providers=_provider_configs(os.getenv("SAZEHBAN_AI_PROVIDERS", "")),
    )
