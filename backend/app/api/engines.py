from __future__ import annotations

import os

from app.ai.provider_probe import probe_openai_compatible_provider
from app.media.local_diffusion import local_video_models_ready
from app.media.audio import piper_model_configured
from app.media.storyboard import local_storyboard_model_ready

from fastapi import APIRouter, Depends, Request

from app.api.dependencies import get_database, require_permissions
from app.core.config import Settings
from app.core.security import Principal
from app.core.database import Database

router = APIRouter(prefix="/api/v1", tags=["engines"])


def engine_status(settings: Settings, media_capabilities: dict | None = None) -> dict:
    providers = []
    for provider in sorted(settings.providers, key=lambda item: item.priority):
        credential_ready = (bool(os.getenv(provider.api_key_env, "")) if provider.api_key_env else False)
        policy_enabled = (
            settings.external_ai_enabled if provider.provider_type == "external"
            else settings.local_ai_enabled
        )
        if not provider.enabled:
            state = "disabled"
        elif not policy_enabled:
            state = "policy_disabled"
        elif provider.auth_required and not credential_ready:
            state = "credential_missing"
        else:
            state = "ready"
        if not provider.auth_required:
            credential_ready = True
        providers.append({
            "provider_key": provider.provider_key,
            "provider_type": provider.provider_type,
            "model": provider.model,
            "tasks": list(provider.tasks),
            "priority": provider.priority,
            "enabled": provider.enabled,
            "auth_required": provider.auth_required,
            "credential_ready": credential_ready,
            "status": state,
        })
    # The Android chat client currently submits task_type="text". A provider
    # configured only for code or a future media task must not unlock chat.
    text_ready = any(
        provider["status"] == "ready" and "text" in provider["tasks"]
        for provider in providers
    )
    media = media_capabilities or {
        "video": local_video_models_ready(),
        "persian_narration": piper_model_configured(),
        "storyboard": local_storyboard_model_ready(),
        "ambient_music": True,
        "worker_online": False,
    }
    worker_online = bool(media.get("worker_online", False))
    return {
        "external_processing_enabled": settings.external_ai_enabled,
        "local_processing_enabled": settings.local_ai_enabled,
        "router_status": "ready" if text_ready else "not_ready",
        "supported_tasks": ["text", "code"],
        "planned_tasks": ["media_image", "media_audio", "math"],
        "local_media": {
            "media_audio": {
                "persian_narration": {
                    "engine": "piper_local_fa_IR",
                    "status": "ready" if media.get("persian_narration") else ("not_configured" if worker_online else "worker_offline"),
                    "api_key_required": False,
                },
                "ambient_music": {"engine": "sazehban_procedural_original", "status": "ready" if media.get("ambient_music") else "worker_offline"},
            },
            "storyboard": {
                "engine": "local_transformers_instruct",
                "status": "ready" if media.get("storyboard") else ("deterministic_fallback" if worker_online else "worker_offline"),
                "api_key_required": False,
                "network_inference": False,
            },
            "media_video": {
                "engine": "sazehban_local_diffusion",
                "status": "ready" if media.get("video") else "not_ready",
                "api_key_required": False,
                "requires_cuda": True,
                "supports_storyboard": True,
                "maximum_duration_seconds": 30,
            }
        },
        "local_media_worker_online": worker_online,
        "providers": providers,
    }


@router.get("/engines")
async def list_engines(
    request: Request,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection() as connection:
        row = await (await connection.execute(
            """SELECT is_ready,capabilities FROM service_heartbeats
               WHERE worker_type='media_gpu' AND last_seen > now()-interval '2 minutes'
               ORDER BY last_seen DESC LIMIT 1"""
        )).fetchone()
    capabilities = dict(row["capabilities"] or {}) if row else {}
    capabilities["worker_online"] = row is not None
    if row is not None:
        capabilities["video"] = bool(row["is_ready"] and capabilities.get("video"))
    settings = request.app.state.settings
    result = engine_status(settings, capabilities)

    # Configuration alone must never unlock the Android remote-chat switch.
    # Verify each enabled provider with a short, non-billable /models request.
    configs = {item.provider_key: item for item in settings.providers}
    for provider in result["providers"]:
        if provider["status"] != "ready":
            continue
        config = configs.get(provider["provider_key"])
        if config is not None:
            provider["status"] = await probe_openai_compatible_provider(config)

    text_ready = any(
        item["status"] == "ready" and "text" in item["tasks"]
        for item in result["providers"]
    )
    result["router_status"] = "ready" if text_ready else "not_ready"
    return result
