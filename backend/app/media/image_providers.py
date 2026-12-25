from __future__ import annotations

import base64
import binascii
import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import httpx


class ImageProviderUnavailable(RuntimeError):
    code = "IMAGE_PROVIDER_UNAVAILABLE"


@dataclass(frozen=True)
class ImageProvider:
    provider_key: str
    base_url: str
    model: str
    api_key_env: str
    priority: int = 100
    timeout_seconds: int = 180
    enabled: bool = True
    auth_required: bool = True


def configured_image_providers(raw: str | None = None) -> tuple[ImageProvider, ...]:
    source = os.getenv("SAZEHBAN_IMAGE_PROVIDERS", "") if raw is None else raw
    if not source.strip():
        return ()
    try:
        values: Any = json.loads(source)
    except json.JSONDecodeError as exc:
        raise ValueError("SAZEHBAN_IMAGE_PROVIDERS must be valid JSON") from exc
    if not isinstance(values, list):
        raise ValueError("SAZEHBAN_IMAGE_PROVIDERS must be a JSON array")
    result: list[ImageProvider] = []
    seen: set[str] = set()
    for item in values:
        if not isinstance(item, dict):
            raise ValueError("Each image provider must be an object")
        key = str(item.get("provider_key", "")).strip()
        base_url = str(item.get("base_url", "")).strip().rstrip("/")
        model = str(item.get("model", "")).strip()
        api_key_env = str(item.get("api_key_env", "")).strip()
        auth_required = item.get("auth_required", True)
        if not isinstance(auth_required, bool):
            raise ValueError("image provider auth_required must be boolean")
        if not key or not base_url or not model or key in seen:
            raise ValueError("Image provider key, base_url, model must be present and unique")
        from urllib.parse import urlparse
        parsed = urlparse(base_url)
        if parsed.username or parsed.password or parsed.query or parsed.fragment:
            raise ValueError("Image provider URL cannot contain credentials, query, or fragment")
        if parsed.scheme != "https":
            host = (parsed.hostname or "").lower()
            private_http = parsed.scheme == "http" and (
                host in {"localhost"} or host.endswith((".internal", ".local"))
            )
            if not private_http:
                raise ValueError("Image provider URL must use HTTPS except trusted private self-hosted endpoints")
        if auth_required and not api_key_env:
            raise ValueError("Authenticated image providers require api_key_env")
        priority = int(item.get("priority", 100))
        timeout = int(item.get("timeout_seconds", 180))
        if priority < 0 or not 10 <= timeout <= 600:
            raise ValueError("Image provider priority or timeout is out of range")
        result.append(ImageProvider(
            provider_key=key, base_url=base_url, model=model,
            api_key_env=api_key_env, priority=priority,
            timeout_seconds=timeout, enabled=bool(item.get("enabled", True)),
            auth_required=auth_required,
        ))
        seen.add(key)
    return tuple(sorted((p for p in result if p.enabled), key=lambda p: (p.priority, p.provider_key)))


def image_provider_ready(providers: tuple[ImageProvider, ...]) -> bool:
    return any(
        (not provider.auth_required) or bool(os.getenv(provider.api_key_env, "").strip())
        for provider in providers
    )


def _decode_png(payload: dict[str, Any]) -> bytes:
    data = payload.get("data")
    if not isinstance(data, list) or not data or not isinstance(data[0], dict):
        raise ImageProviderUnavailable("Provider returned no image data")
    encoded = data[0].get("b64_json")
    if not isinstance(encoded, str) or not encoded:
        raise ImageProviderUnavailable("Provider must return b64_json image data")
    try:
        image = base64.b64decode(encoded, validate=True)
    except (ValueError, binascii.Error) as exc:
        raise ImageProviderUnavailable("Provider returned invalid base64 image data") from exc
    if len(image) < 1024 or not image.startswith(b"\\x89PNG\\r\\n\\x1a\\n"):
        raise ImageProviderUnavailable("Provider output is not a valid PNG")
    return image


def generate_provider_image(
    providers: tuple[ImageProvider, ...],
    prompt: str,
    output_path: str | Path,
    width: int = 1024,
    height: int = 1024,
    negative_prompt: str | None = None,
    seed: int | None = None,
) -> Path:
    if not prompt or not prompt.strip():
        raise ValueError("IMAGE_PROMPT_EMPTY")
    failures: list[str] = []
    for provider in providers:
        api_key = os.getenv(provider.api_key_env, "").strip() if provider.auth_required else ""
        if provider.auth_required and not api_key:
            failures.append(f"{provider.provider_key}: missing server credential")
            continue
        endpoint = provider.base_url + "/images/generations"
        headers = {"Accept": "application/json"}
        if api_key:
            headers["Authorization"] = f"Bearer {api_key}"
        body: dict[str, Any] = {
            "model": provider.model,
            "prompt": prompt.strip()[:4000],
            "size": f"{width}x{height}",
            "n": 1,
            "response_format": "b64_json",
        }
        if negative_prompt:
            body["negative_prompt"] = negative_prompt[:1000]
        if seed is not None:
            body["seed"] = int(seed)
        try:
            with httpx.Client(timeout=provider.timeout_seconds, follow_redirects=False) as client:
                response = client.post(endpoint, headers=headers, json=body)
                response.raise_for_status()
                image_bytes = _decode_png(response.json())
            destination = Path(output_path).resolve()
            destination.parent.mkdir(parents=True, exist_ok=True)
            partial = destination.with_name(destination.name + ".partial")
            try:
                partial.write_bytes(image_bytes)
                os.replace(partial, destination)
            finally:
                partial.unlink(missing_ok=True)
            return destination
        except (httpx.HTTPError, ValueError, ImageProviderUnavailable) as exc:
            # Do not log prompts, credentials, provider response bodies, or URLs.
            failures.append(f"{provider.provider_key}: {type(exc).__name__}")
    raise ImageProviderUnavailable("All configured image providers failed: " + ", ".join(failures))


def generate_image(
    providers: tuple[ImageProvider, ...],
    external_enabled: bool,
    prompt: str,
    output_path: str | Path,
    width: int = 1024,
    height: int = 1024,
    negative_prompt: str | None = None,
    seed: int | None = None,
) -> Path:
    if external_enabled and providers:
        return generate_provider_image(
            providers, prompt, output_path, width, height, negative_prompt, seed
        )
    from app.media.local_diffusion import generate_local_image
    return generate_local_image(
        prompt, output_path, width, height, negative_prompt, seed
    )
