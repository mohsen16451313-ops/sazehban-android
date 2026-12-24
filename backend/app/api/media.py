from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import Response
from pydantic import BaseModel, Field

from app.api.dependencies import require_permissions
from app.core.security import Principal
from app.media.renderer import RendererUnavailable, render_motion_graphic
from app.media.storyboard import create_storyboard

router = APIRouter(prefix="/api/v1/media", tags=["media"])


class VideoRenderRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=4000)
    duration_seconds: int = Field(default=12, ge=6, le=30)


@router.post("/video/render", response_class=Response)
async def render_video(
    body: VideoRenderRequest,
    principal: Principal = Depends(require_permissions("chat.use")),
) -> Response:
    del principal  # Authentication and tenant permission are enforced by dependency.
    try:
        storyboard = create_storyboard(body.prompt, body.duration_seconds)
        mp4 = await run_in_threadpool(render_motion_graphic, storyboard)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except RendererUnavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=500, detail="Local video rendering failed") from exc
    return Response(
        content=mp4, media_type="video/mp4",
        headers={"Content-Disposition": 'attachment; filename="sazehban-video.mp4"',
                 "Cache-Control": "no-store"},
    )
