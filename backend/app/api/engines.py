from __future__ import annotations

import os
import shutil
from pathlib import Path
from app.media.local_diffusion import local_video_models_ready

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
            "media_video": {
                "engine": "sazehban_local_diffusion",
                "status": "ready" if local_video_models_ready() and shutil.which("ffmpeg") and any(Path(p).is_file() for p in (
                    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                    "/usr/share/fonts/truetype/noto/NotoSansArabic-Regular.ttf",
                    "/usr/share/fonts/truetype/freefont/FreeSans.ttf",
                )) else "dependencies_missing",
                "api_key_required": False,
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
