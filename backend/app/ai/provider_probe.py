from __future__ import annotations

import os

import httpx

from app.core.config import ProviderConfig


async def probe_openai_compatible_provider(config: ProviderConfig) -> str:
    """Verify that the configured OpenAI-compatible endpoint answers /models.

    This is a bounded connectivity/readiness check, not a billable generation.
    Never return URLs, credentials, or raw provider response bodies to clients.
    """
    headers = {"Accept": "application/json"}
    api_key = os.getenv(config.api_key_env, "") if config.api_key_env else ""
    if config.auth_required and not api_key:
        return "credential_missing"
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"

    try:
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(4.0, connect=2.0),
            follow_redirects=False,
        ) as client:
            response = await client.get(
                f"{config.base_url.rstrip('/')}/models",
                headers=headers,
            )
    except httpx.HTTPError:
        return "endpoint_unreachable"

    if response.status_code in (401, 403):
        return "authentication_failed"
    if response.status_code != 200:
        return "endpoint_unavailable"
    try:
        payload = response.json()
    except ValueError:
        return "invalid_endpoint_response"
    if not isinstance(payload, dict) or not isinstance(payload.get("data"), list):
        return "invalid_endpoint_response"
    # A healthy gateway is not sufficient: the exact configured model must
    # appear in its live catalog, otherwise the first user request would fail.
    model_ids = {
        item.get("id")
        for item in payload["data"]
        if isinstance(item, dict) and isinstance(item.get("id"), str)
    }
    if config.model not in model_ids:
        return "model_unavailable"
    return "ready"
