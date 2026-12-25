from __future__ import annotations

import os
from pathlib import Path
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field, field_validator
from psycopg.types.json import Jsonb

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal

router = APIRouter(prefix="/api/v1/media", tags=["media"])


class VideoRenderRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=4000)
    duration_seconds: int = Field(default=12, ge=6, le=30)
    narration_text: str | None = Field(default=None, max_length=5000)
    narration_requested: bool = False
    idempotency_key: str | None = Field(default=None, min_length=8, max_length=100)


def _media_root() -> Path:
    return Path(os.getenv("SAZEHBAN_MEDIA_ROOT", "/var/lib/sazehban/media")).resolve()


def _asset_path(storage_key: str) -> Path:
    root = _media_root()
    candidate = (root / storage_key).resolve()
    if candidate == root or root not in candidate.parents:
        raise HTTPException(status_code=500, detail="Invalid media asset location")
    return candidate


@router.post("/video/jobs", status_code=202)
async def enqueue_video(
    body: VideoRenderRequest,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database),
) -> dict:
    prompt = body.prompt.strip()
    if not prompt:
        raise HTTPException(status_code=422, detail="شرح فیلم خالی است.")
    idem = body.idempotency_key or str(uuid4())
    payload = {
        "prompt": prompt,
        "duration_seconds": body.duration_seconds,
        "narration_text": body.narration_text.strip()[:5000] if body.narration_text else None,
        "narration_requested": body.narration_requested,
        "requested_by": str(principal.user_id),
    }
    async with database.connection(principal.organization_id) as connection:
        await connection.execute(
            "SELECT pg_advisory_xact_lock(hashtext(%s), hashtext(%s))",
            (str(principal.organization_id), idem),
        )
        existing = await (await connection.execute(
            """SELECT id,status,payload FROM background_jobs
               WHERE organization_id=%s AND idempotency_key=%s""",
            (principal.organization_id, idem),
        )).fetchone()
        if existing:
            if (existing["payload"].get("prompt") != prompt or
                existing["payload"].get("duration_seconds") != body.duration_seconds or
                existing["payload"].get("narration_text") != payload["narration_text"] or
                existing["payload"].get("narration_requested", False) != body.narration_requested):
                raise HTTPException(status_code=409, detail="کلید تکرار برای درخواست دیگری استفاده شده است.")
            return {"job_id": str(existing["id"]), "status": existing["status"],
                    "idempotent_replay": True}
        row = await (await connection.execute(
            """INSERT INTO background_jobs(
                   organization_id,job_type,status,idempotency_key,payload
               ) VALUES (%s,'ai_media_video','queued',%s,%s)
               RETURNING id,status,created_at""",
            (principal.organization_id, idem, Jsonb(payload)),
        )).fetchone()
        await connection.execute(
            """INSERT INTO audit_logs(
                   organization_id,actor_user_id,actor_type,action,resource_type,
                   resource_id,request_id,result,metadata
               ) VALUES (%s,%s,'user','MEDIA_VIDEO_ENQUEUED','background_job',
                         %s,%s,'success',jsonb_build_object('duration_seconds',%s))""",
            (principal.organization_id, principal.user_id, row["id"], row["id"],
             body.duration_seconds),
        )
    return {"job_id": str(row["id"]), "status": "queued", "idempotent_replay": False}


@router.get("/video/jobs/{job_id}")
async def get_video_job(
    job_id: UUID,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """SELECT j.id,j.status,j.progress_percent,j.attempts,j.last_error,
                      j.created_at,j.completed_at,a.byte_size,a.sha256
               FROM background_jobs j
               LEFT JOIN media_assets a
                 ON a.organization_id=j.organization_id AND a.job_id=j.id
               WHERE j.organization_id=%s AND j.id=%s AND j.job_type='ai_media_video'""",
            (principal.organization_id, job_id),
        )).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="وضعیت درخواست ویدئو پیدا نشد.")
    return {
        "job_id": str(row["id"]), "status": row["status"],
        "progress_percent": row["progress_percent"], "attempts": row["attempts"],
        "error": ("پردازش ویدئو انجام نشد؛ جزئیات فنی در گزارش مدیر ثبت شده است."
                  if row["last_error"] else None),
        "created_at": row["created_at"], "completed_at": row["completed_at"],
        "byte_size": row["byte_size"], "sha256": row["sha256"],
        "download_url": (f"/api/v1/media/video/jobs/{job_id}/download"
                         if row["byte_size"] else None),
    }


@router.get("/video/jobs/{job_id}/download", response_class=FileResponse)
async def download_video(
    job_id: UUID,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database),
) -> FileResponse:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """SELECT storage_key,byte_size FROM media_assets
               WHERE organization_id=%s AND job_id=%s""",
            (principal.organization_id, job_id),
        )).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="فایل ویدئو هنوز آماده نیست.")
    path = _asset_path(row["storage_key"])
    if not path.is_file() or path.stat().st_size != row["byte_size"]:
        raise HTTPException(status_code=410, detail="فایل خروجی در دسترس نیست.")
    return FileResponse(path, media_type="video/mp4",
                        filename=f"sazehban-{job_id}.mp4",
                        headers={"Cache-Control": "private, no-store"})


class ImageRenderRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=4000)
    width: int = Field(default=1024, ge=512, le=1536)
    height: int = Field(default=1024, ge=512, le=1536)
    negative_prompt: str | None = Field(default=None, max_length=1000)
    seed: int | None = Field(default=None, ge=0, le=4294967295)
    idempotency_key: str | None = Field(default=None, min_length=8, max_length=100)

    @field_validator("prompt")
    @classmethod
    def normalize_prompt(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("شرح تصویر خالی است.")
        return value


@router.post("/image/jobs", status_code=202)
async def enqueue_image(body: ImageRenderRequest,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database)) -> dict:
    prompt = body.prompt.strip()
    if not prompt:
        raise HTTPException(status_code=422, detail="شرح تصویر خالی است.")
    idem = body.idempotency_key or str(uuid4())
    payload = {"prompt": prompt, "width": body.width, "height": body.height,
        "negative_prompt": body.negative_prompt, "seed": body.seed,
        "requested_by": str(principal.user_id)}
    async with database.connection(principal.organization_id) as connection:
        await connection.execute("SELECT pg_advisory_xact_lock(hashtext(%s), hashtext(%s))",
            (str(principal.organization_id), idem))
        existing = await (await connection.execute(
            """SELECT id,status,payload FROM background_jobs
               WHERE organization_id=%s AND idempotency_key=%s""",
            (principal.organization_id, idem))).fetchone()
        if existing:
            for key in ("prompt", "width", "height", "negative_prompt", "seed"):
                if existing["payload"].get(key) != payload[key]:
                    raise HTTPException(status_code=409, detail="کلید تکرار برای درخواست دیگری استفاده شده است.")
            return {"job_id": str(existing["id"]), "status": existing["status"], "idempotent_replay": True}
        row = await (await connection.execute(
            """INSERT INTO background_jobs(organization_id,job_type,status,idempotency_key,payload)
               VALUES (%s,'ai_media_image','queued',%s,%s) RETURNING id,status""",
            (principal.organization_id, idem, Jsonb(payload)))).fetchone()
        await connection.execute(
            """INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
               resource_type,resource_id,request_id,result,metadata)
               VALUES (%s,%s,'user','MEDIA_IMAGE_ENQUEUED','background_job',%s,%s,
               'success',jsonb_build_object('width',%s,'height',%s))""",
            (principal.organization_id, principal.user_id, row["id"], row["id"], body.width, body.height))
    return {"job_id": str(row["id"]), "status": "queued", "idempotent_replay": False}


@router.get("/image/jobs/{job_id}")
async def get_image_job(job_id: UUID,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database)) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """SELECT j.id,j.status,j.progress_percent,j.attempts,j.last_error,j.created_at,
                      j.completed_at,a.byte_size,a.sha256
               FROM background_jobs j LEFT JOIN media_assets a
               ON a.organization_id=j.organization_id AND a.job_id=j.id
               WHERE j.organization_id=%s AND j.id=%s AND j.job_type='ai_media_image'""",
            (principal.organization_id, job_id))).fetchone()
        readiness = await (await connection.execute(
            """SELECT EXISTS (
                   SELECT 1 FROM service_heartbeats
                   WHERE worker_type IN ('media_gpu','media') AND is_ready
                     AND capabilities->>'image'='true'
                     AND last_seen > now() - interval '90 seconds'
               ) AS model_ready"""
        )).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="وضعیت درخواست تصویر پیدا نشد.")
    return {"job_id": str(row["id"]), "status": row["status"],
        "progress_percent": row["progress_percent"], "attempts": row["attempts"],
        "error": "تولید تصویر انجام نشد؛ جزئیات فنی در گزارش مدیر ثبت شده است." if row["last_error"] else None,
        "created_at": row["created_at"], "completed_at": row["completed_at"],
        "byte_size": row["byte_size"], "sha256": row["sha256"],
        "download_url": f"/api/v1/media/image/jobs/{job_id}/download" if row["byte_size"] else None,
        "model_ready": bool(readiness["model_ready"])}


@router.get("/image/jobs/{job_id}/download", response_class=FileResponse)
async def download_image(job_id: UUID,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database)) -> FileResponse:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """SELECT storage_key,byte_size FROM media_assets
               WHERE organization_id=%s AND job_id=%s""",
            (principal.organization_id, job_id))).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="فایل تصویر هنوز آماده نیست.")
    path = _asset_path(row["storage_key"])
    if not path.is_file() or path.stat().st_size != row["byte_size"]:
        raise HTTPException(status_code=410, detail="فایل خروجی در دسترس نیست.")
    return FileResponse(path, media_type="image/png", filename=f"sazehban-{job_id}.png",
        headers={"Cache-Control": "private, no-store"})
