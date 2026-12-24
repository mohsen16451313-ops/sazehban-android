from __future__ import annotations

import os
from app.media.local_diffusion import local_video_models_ready
from app.media.audio import piper_model_configured
from app.media.storyboard import local_storyboard_model_ready

from fastapi import APIRouter, Depends, Request

from app.api.dependencies import require_permissions
from app.core.config import Settings
from app.core.security import Principal

router = APIRouter(prefix="/api/v1", tags=["engines"])


def engine_status(settings: Settings) -> dict:
    providers = []
    for provider in sorted(settings.providers, key=lambda item: item.priority):
        credential_ready = bool(os.getenv(provider.api_key_env, ""))
        if not settings.external_ai_enabled:
            state = "policy_disabled"
        elif not provider.enabled:
            state = "disabled"
        elif not credential_ready:
            state = "credential_missing"
        else:
            state = "ready"
        providers.append({
            "provider_key": provider.provider_key,
            "model": provider.model,
            "tasks": list(provider.tasks),
            "priority": provider.priority,
            "enabled": provider.enabled,
            "credential_ready": credential_ready,
            "status": state,
        })
    # The Android chat client currently submits task_type="text". A provider
    # configured only for code or a future media task must not unlock chat.
    text_ready = any(
        provider["status"] == "ready" and "text" in provider["tasks"]
        for provider in providers
    )
    return {
        "external_processing_enabled": settings.external_ai_enabled,
        "router_status": "ready" if text_ready else "not_ready",
        "supported_tasks": ["text", "code"],
        "planned_tasks": ["media_image", "media_audio", "math"],
        "local_media": {
            "media_audio": {
                "persian_narration": {
                    "engine": "piper_local_fa_IR",
                    "status": "configured" if piper_model_configured() else "not_configured",
                    "api_key_required": False,
                },
                "ambient_music": {"engine": "sazehban_procedural_original", "status": "ready"},
            },
            "storyboard": {
                "engine": "local_transformers_instruct",
                "status": "configured" if local_storyboard_model_ready() else "deterministic_fallback",
                "api_key_required": False,
                "network_inference": False,
            },
            "media_video": {
                "engine": "sazehban_local_diffusion",
                "status": "ready" if local_video_models_ready() else "not_ready",
                "api_key_required": False,
                "requires_cuda": True,
                "supports_storyboard": True,
                "maximum_duration_seconds": 30,
            }
        },
        "providers": providers,
    }


@router.get("/engines")
async def list_engines(
    request: Request,
    principal: Principal = Depends(require_permissions("chat.use")),
) -> dict:
    return engine_status(request.app.state.settings)
