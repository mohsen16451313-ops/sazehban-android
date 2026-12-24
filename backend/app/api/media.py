from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import Response
from pydantic import BaseModel, Field

from app.api.dependencies import require_permissions
from app.core.security import Principal
from app.media.local_diffusion import LocalModelUnavailable, generate_local_video
from app.media.renderer import RendererUnavailable, render_motion_graphic
from app.media.storyboard import create_storyboard

router = APIRouter(prefix="/api/v1/media", tags=["media"])


class VideoRenderRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=4000)
    duration_seconds: int = Field(default=6, ge=2, le=6)


@router.post("/video/render", response_class=Response)
async def render_video(
    body: VideoRenderRequest,
    principal: Principal = Depends(require_permissions("chat.use")),
) -> Response:
    del principal  # Authentication and tenant permission are enforced by dependency.
    try:
        mp4 = await run_in_threadpool(generate_local_video, body.prompt, body.duration_seconds)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except LocalModelUnavailable as exc:
        raise HTTPException(status_code=503, detail="موتور محلی ویدئو آماده نیست؛ مدل‌های محلی و GPU باید روی سرور نصب شوند.") from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=500, detail="Local video rendering failed") from exc
    return Response(
        content=mp4, media_type="video/mp4",
        headers={"Content-Disposition": 'attachment; filename="sazehban-video.mp4"',
                 "Cache-Control": "no-store"},
    )
