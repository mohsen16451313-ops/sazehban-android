from __future__ import annotations

import ipaddress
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
    provider_type: str = "external"
    auth_required: bool = True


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
    local_ai_enabled: bool = True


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
        provider_type = str(item.get("provider_type", "external")).strip().lower()
        api_key_env = str(item.get("api_key_env", "")).strip()
        auth_required = item.get("auth_required", provider_type != "self_hosted")
        if not isinstance(auth_required, bool):
            raise ValueError("auth_required must be a boolean")
        if provider_type not in {"external", "self_hosted"} or not all((key, base_url, model)) or key in seen:
            raise ValueError("Provider key, base_url, model and unique provider identity are required")
        if provider_type == "external" and (not api_key_env or not auth_required):
            raise ValueError("External providers require an API-key environment variable")
        if auth_required and not api_key_env:
            raise ValueError("Authenticated providers require api_key_env")
        parsed_url = urlparse(base_url)
        if parsed_url.username or parsed_url.password:
            raise ValueError("Provider credentials must not be embedded in base_url")
        if parsed_url.scheme != "https":
            if parsed_url.scheme != "http" or provider_type != "self_hosted":
                raise ValueError("Provider base_url must use HTTPS except for approved self-hosted endpoints")
            host = (parsed_url.hostname or "").lower()
            trusted_internal_name = host in {"localhost", "qwen.internal", "vllm.internal", "llm.internal"} or host.endswith((".internal", ".local"))
            private_address = False
            try:
                address = ipaddress.ip_address(host)
                private_address = address.is_private or address.is_loopback
            except ValueError:
                pass
            if not (trusted_internal_name or private_address):
                raise ValueError("Plain HTTP self-hosted endpoints must use loopback, a private IP, or an internal DNS name")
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
            provider_type=provider_type,
            auth_required=auth_required,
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
        local_ai_enabled=os.getenv("SAZEHBAN_LOCAL_AI_ENABLED", "true").lower() == "true",
    )
