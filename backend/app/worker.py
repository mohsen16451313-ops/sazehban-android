from __future__ import annotations

import asyncio
import hashlib
import logging
import os
import socket
from pathlib import Path
from uuid import UUID, uuid4

from psycopg.types.json import Jsonb

from app.ai.providers import configured_engines
from app.ai.router import EngineRequest, EngineRouter, TaskType
from app.core.config import get_settings
from app.core.database import Database
from app.media.local_diffusion import LocalModelUnavailable, generate_local_video
from app.media.image_providers import configured_image_providers, generate_image, image_provider_ready
from app.media.audio import LocalAudioUnavailable

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("sazehban.worker")


class MemoryAudit:
    def __init__(self):
        self.events = []

    async def record(self, event):
        self.events.append(event)


async def claim_one(database: Database, organization_id: UUID, worker_id: str,
                    job_type: str = "ai_chat"):
    async with database.connection(organization_id) as connection:
        row = await (await connection.execute(
            """
            SELECT id,organization_id,payload,attempts,job_type
            FROM background_jobs
            WHERE organization_id=%s AND job_type=%s
              AND ((status='queued' AND available_at<=now())
                OR (status='running' AND (locked_at IS NULL OR locked_at < now() - interval '20 minutes')))
            ORDER BY available_at,created_at
            LIMIT 1 FOR UPDATE SKIP LOCKED
            """, (organization_id, job_type)
        )).fetchone()
        if row is None:
            return None
        await connection.execute(
            """
            UPDATE background_jobs
            SET status='running',attempts=attempts+1,locked_at=now(),
                worker_id=%s,last_error=NULL,progress_percent=5
            WHERE organization_id=%s AND id=%s
            """, (worker_id, organization_id, row["id"])
        )
        row["attempts"] += 1
        row["worker_id"] = worker_id
        return row


async def write_engine_events(database, organization_id, job_id, events):
    async with database.connection(organization_id) as connection:
        for event in events:
            if isinstance(event, dict):
                values = (event.get("provider_key"), event.get("task", "text"),
                          event.get("status", "UNKNOWN"), event.get("input_tokens"),
                          event.get("output_tokens"), event.get("actual_cost_minor"),
                          event.get("error_code"))
            else:
                values = (event.provider_key, event.task, event.status,
                          None, None, None, event.error_code)
            await connection.execute(
                """
                INSERT INTO engine_runs(
                    organization_id,request_id,provider_key,task_type,status,
                    input_tokens,output_tokens,cost_minor,error_code
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)
                """, (organization_id, job_id, *values)
            )




def _media_attempt_storage_paths(
    media_root: Path, organization_id: UUID, job_id: UUID, extension: str
) -> tuple[str, Path, Path]:
    """Return an immutable destination and unique staging path for one attempt."""
    if extension not in {".png", ".mp4"}:
        raise ValueError("Unsupported media extension")
    attempt_id = uuid4().hex
    relative_key = f"{organization_id}/{job_id}/{attempt_id}{extension}"
    destination = (media_root / relative_key).resolve()
    if media_root.resolve() not in destination.parents:
        raise ValueError("Invalid media storage path")
    staging = destination.with_name(f"{attempt_id}.partial{extension}")
    return relative_key, destination, staging


class JobLeaseLost(RuntimeError):
    """Raised when this worker no longer owns a running media job."""


async def _fail_job(database, job, error_code: str, settings, action: str, retryable: bool = True):
    org_id, job_id = job["organization_id"], job["id"]
    retry = retryable and job["attempts"] < settings.worker_max_attempts
    async with database.connection(org_id) as connection:
        cursor = await connection.execute(
            """
            UPDATE background_jobs
            SET status=%s,
                available_at=CASE WHEN %s THEN now()+make_interval(secs => %s) ELSE available_at END,
                completed_at=CASE WHEN %s THEN NULL ELSE now() END,
                locked_at=NULL,worker_id=NULL,last_error=%s,progress_percent=0
            WHERE organization_id=%s AND id=%s AND status='running' AND worker_id=%s
            """,
            ("queued" if retry else "failed", retry, min(900, 2 ** job["attempts"]),
             retry, error_code[:100], org_id, job_id, job["worker_id"])
        )
        if cursor.rowcount != 1:
            logger.warning("Worker %s no longer owns job %s; failure update ignored", job["worker_id"], job_id)
            return False
        await connection.execute(
            """
            INSERT INTO audit_logs(
                organization_id,actor_type,action,resource_type,resource_id,
                request_id,result,metadata
            ) VALUES (%s,'worker',%s,'background_job',%s,%s,%s,
                      jsonb_build_object('error_code',%s,'retry',%s))
            """,
            (org_id, action, job_id, job_id, "retrying" if retry else "failed",
             error_code[:100], retry)
        )
    logger.warning("Job %s failed (%s), retry=%s", job_id, error_code, retry)


async def _update_media_progress(database: Database, job: dict, percent: int):
    async with database.connection(job["organization_id"]) as connection:
        cursor = await connection.execute(
            """UPDATE background_jobs
               SET progress_percent=GREATEST(progress_percent,%s),locked_at=now()
               WHERE organization_id=%s AND id=%s AND status='running'
                 AND worker_id=%s""",
            (max(5, min(95, percent)), job["organization_id"], job["id"], job["worker_id"]),
        )
        if cursor.rowcount != 1:
            raise JobLeaseLost(f"Worker lost ownership of job {job['id']}")


async def _renew_media_lease(database: Database, job: dict):
    while True:
        await asyncio.sleep(45)
        async with database.connection(job["organization_id"]) as connection:
            cursor = await connection.execute(
                """UPDATE background_jobs SET locked_at=now()
                   WHERE organization_id=%s AND id=%s AND status='running'
                     AND worker_id=%s""",
                (job["organization_id"], job["id"], job["worker_id"]),
            )
            if cursor.rowcount != 1:
                raise JobLeaseLost(f"Worker lost ownership of job {job['id']}")


async def process_media_video(database: Database, job: dict, settings):
    org_id, job_id, payload = job["organization_id"], job["id"], job["payload"]
    media_root = Path(os.getenv("SAZEHBAN_MEDIA_ROOT", "/var/lib/sazehban/media")).resolve()
    relative_key, destination, staging = _media_attempt_storage_paths(
        media_root, org_id, job_id, ".mp4"
    )
    if media_root not in destination.parents:
        await _fail_job(database, job, "INVALID_MEDIA_PATH", settings, "MEDIA_VIDEO_FAILED")
        return
    lease_task = asyncio.create_task(_renew_media_lease(database, job))
    loop = asyncio.get_running_loop()
    def report_progress(percent: int):
        try:
            asyncio.run_coroutine_threadsafe(
                _update_media_progress(database, job, percent), loop
            ).result(timeout=15)
        except Exception:
            logger.warning("Could not update progress for media job %s", job_id)
    try:
        destination.parent.mkdir(parents=True, exist_ok=True)
        await asyncio.to_thread(
            generate_local_video, payload["prompt"],
            int(payload.get("duration_seconds", 12)), staging, report_progress, payload.get("narration_text"), bool(payload.get("narration_requested", False))
        )
        if not staging.is_file() or staging.stat().st_size < 1024:
            raise RuntimeError("MEDIA_OUTPUT_INVALID")
        digest = hashlib.sha256()
        with staging.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        if lease_task.done():
            await lease_task
        async with database.connection(org_id) as connection:
            cursor = await connection.execute(
                """
                UPDATE background_jobs SET status='succeeded',completed_at=now(),
                    locked_at=NULL,worker_id=NULL,last_error=NULL,progress_percent=100
                WHERE organization_id=%s AND id=%s AND status='running' AND worker_id=%s
                """, (org_id, job_id, job["worker_id"])
            )
            if cursor.rowcount != 1:
                raise JobLeaseLost(f"Worker lost ownership of job {job_id}")
            os.replace(staging, destination)
            await connection.execute(
                """
                INSERT INTO media_assets(
                    organization_id,job_id,storage_key,mime_type,byte_size,sha256
                ) VALUES (%s,%s,%s,'video/mp4',%s,%s)
                ON CONFLICT (organization_id,job_id) DO UPDATE
                SET storage_key=EXCLUDED.storage_key,byte_size=EXCLUDED.byte_size,
                    sha256=EXCLUDED.sha256,created_at=now()
                """, (org_id, job_id, relative_key, destination.stat().st_size, digest.hexdigest())
            )
            await connection.execute(
                """
                INSERT INTO audit_logs(
                    organization_id,actor_type,action,resource_type,resource_id,
                    request_id,result,metadata
                ) VALUES (%s,'worker','MEDIA_VIDEO_COMPLETED','background_job',%s,%s,
                          'success',jsonb_build_object('byte_size',%s,'sha256',%s))
                """, (org_id, job_id, job_id, destination.stat().st_size, digest.hexdigest())
            )
    except Exception as exc:
        staging.unlink(missing_ok=True)
        code = getattr(exc, "code", type(exc).__name__.upper())
        retryable = not isinstance(exc, (LocalModelUnavailable, LocalAudioUnavailable, ValueError, JobLeaseLost))
        await _fail_job(database, job, code, settings, "MEDIA_VIDEO_FAILED", retryable)
    finally:
        lease_task.cancel()
        await asyncio.gather(lease_task, return_exceptions=True)


async def load_chat_history(database: Database, organization_id: UUID,
                           conversation_id: UUID, current_job_id: UUID) -> tuple[dict, ...]:
    """Load prior turns only; the current user turn is already sent as prompt."""
    async with database.connection(organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT role_key,content FROM conversation_messages
            WHERE organization_id=%s AND conversation_id=%s
              AND role_key IN ('user','assistant')
              AND metadata->>'job_id' IS DISTINCT FROM %s
            ORDER BY created_at DESC,id DESC LIMIT 12
            """,
            (organization_id, conversation_id, str(current_job_id)),
        )).fetchall()
    return tuple(
        {"role": row["role_key"], "content": row["content"][:3000]}
        for row in reversed(rows)
    )


async def process_chat_job(database: Database, job: dict, settings):
    org_id, job_id, payload = job["organization_id"], job["id"], job["payload"]
    audit = MemoryAudit()
    engines = configured_engines(
        settings.providers,
        external_enabled=settings.external_ai_enabled,
        local_enabled=settings.local_ai_enabled,
    )
    result = None
    error_code = "NO_PROVIDER_CONFIGURED" if engines or settings.local_ai_enabled or settings.external_ai_enabled else "AI_ROUTER_DISABLED"
    if engines:
        router = EngineRouter(engines, audit, max_concurrency=2)
        try:
            history = await load_chat_history(
                database, org_id, UUID(payload["conversation_id"]), job_id
            )
            result = await router.dispatch(EngineRequest(
                request_id=str(job_id), organization_id=str(org_id),
                task=TaskType(payload.get("task_type", "text")), prompt=payload["content"],
                max_cost_minor=int(payload["max_cost_minor"]),
                max_output_tokens=int(payload["max_output_tokens"]),
                context_messages=history,
            ))
            error_code = ""
        except Exception as exc:
            error_code = getattr(exc, "code", type(exc).__name__.upper())
        finally:
            await asyncio.gather(*(engine.close() for engine in engines), return_exceptions=True)

    await write_engine_events(database, org_id, job_id, audit.events)
    async with database.connection(org_id) as connection:
        if result is not None:
            cursor = await connection.execute(
                """
                UPDATE background_jobs SET status='succeeded',completed_at=now(),
                    locked_at=NULL,worker_id=NULL,last_error=NULL,progress_percent=100
                WHERE organization_id=%s AND id=%s AND status='running' AND worker_id=%s
                """, (org_id, job_id, job["worker_id"])
            )
            if cursor.rowcount != 1:
                logger.warning("Stale chat worker %s cannot complete job %s", job["worker_id"], job_id)
                return
            await connection.execute(
                """
                INSERT INTO conversation_messages(
                    organization_id,conversation_id,role_key,content,metadata
                ) VALUES (%s,%s,'assistant',%s,%s)
                """,
                (org_id, UUID(payload["conversation_id"]), result.output,
                 Jsonb({"provider_key": result.provider_key, "job_id": str(job_id),
                        "input_tokens": result.input_tokens, "output_tokens": result.output_tokens,
                        "cost_minor": result.actual_cost_minor, "currency": "USD"})),
            )
            await connection.execute(
                """
                INSERT INTO audit_logs(
                    organization_id,actor_type,action,resource_type,resource_id,
                    request_id,result,metadata
                ) VALUES (%s,'worker','AI_CHAT_COMPLETED','background_job',%s,%s,
                          'success',jsonb_build_object('provider_key',%s))
                """, (org_id, job_id, job_id, result.provider_key)
            )
        else:
            retry = (job["attempts"] < settings.worker_max_attempts
                     and error_code not in {"NO_PROVIDER_CONFIGURED", "AI_ROUTER_DISABLED"})
            cursor = await connection.execute(
                """
                UPDATE background_jobs
                SET status=%s,
                    available_at=CASE WHEN %s THEN now()+make_interval(secs => %s) ELSE available_at END,
                    completed_at=CASE WHEN %s THEN NULL ELSE now() END,
                    locked_at=NULL,worker_id=NULL,last_error=%s,progress_percent=0
                WHERE organization_id=%s AND id=%s AND status='running' AND worker_id=%s
                """,
                ("queued" if retry else "failed", retry, min(300, 2 ** job["attempts"]),
                 retry, error_code or "PROCESSING_FAILED", org_id, job_id, job["worker_id"])
            )
            if cursor.rowcount != 1:
                logger.warning("Stale chat worker %s cannot fail job %s", job["worker_id"], job_id)
                return
            await connection.execute(
                """
                INSERT INTO audit_logs(
                    organization_id,actor_type,action,resource_type,resource_id,
                    request_id,result,metadata
                ) VALUES (%s,'worker','AI_CHAT_FAILED','background_job',%s,%s,%s,
                          jsonb_build_object('error_code',%s,'retry',%s))
                """,
                (org_id, job_id, job_id, "retrying" if retry else "failed",
                 error_code or "PROCESSING_FAILED", retry)
            )
            logger.warning("Job %s failed (%s), retry=%s", job_id, error_code, retry)


async def run_worker():
    settings = get_settings()
    if not settings.database_url:
        raise RuntimeError("DATABASE_URL is required for the worker")
    database = Database(settings.database_url, min_size=1, max_size=5)
    await database.open()
    worker_id = f"{socket.gethostname()}-{uuid4().hex[:8]}"
    logger.info("Worker started: %s", worker_id)
    try:
        while True:
            processed = False
            async with database.connection() as connection:
                organizations = await (await connection.execute(
                    "SELECT id FROM organizations ORDER BY created_at"
                )).fetchall()
            for item in organizations:
                chat_job = await claim_one(database, item["id"], worker_id, "ai_chat")
                if chat_job:
                    processed = True
                    await process_chat_job(database, chat_job, settings)
            if not processed:
                await asyncio.sleep(settings.worker_poll_seconds)
    finally:
        await database.close()


if __name__ == "__main__":
    asyncio.run(run_worker())


def _render_image_payload(payload: dict, staging: Path) -> Path:
    providers = configured_image_providers()
    external_enabled = (
        os.getenv("SAZEHBAN_IMAGE_EXTERNAL_ENABLED", "false").lower() == "true"
        and image_provider_ready(providers)
    )
    return generate_image(
        providers,
        external_enabled,
        payload["prompt"],
        staging,
        int(payload.get("width", 1024)),
        int(payload.get("height", 1024)),
        payload.get("negative_prompt"),
        payload.get("seed"),
    )


async def process_media_image(database: Database, job: dict, settings):
    org_id, job_id, payload = job["organization_id"], job["id"], job["payload"]
    root = Path(os.getenv("SAZEHBAN_MEDIA_ROOT", "/var/lib/sazehban/media")).resolve()
    relative_key, destination, staging = _media_attempt_storage_paths(
        root, org_id, job_id, ".png"
    )
    if root not in destination.parents:
        await _fail_job(database, job, "INVALID_MEDIA_PATH", settings, "MEDIA_IMAGE_FAILED", False)
        return
    lease_task = asyncio.create_task(_renew_media_lease(database, job))
    try:
        await _update_media_progress(database, job, 10)
        destination.parent.mkdir(parents=True, exist_ok=True)
        await asyncio.to_thread(_render_image_payload, payload, staging)
        if not staging.is_file() or staging.stat().st_size < 1024:
            raise RuntimeError("IMAGE_OUTPUT_INVALID")
        digest = hashlib.sha256()
        with staging.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        if lease_task.done():
            await lease_task
        async with database.connection(org_id) as connection:
            cursor = await connection.execute(
                """UPDATE background_jobs SET status='succeeded',completed_at=now(),
                   locked_at=NULL,worker_id=NULL,last_error=NULL,progress_percent=100
                   WHERE organization_id=%s AND id=%s AND status='running' AND worker_id=%s""",
                (org_id, job_id, job["worker_id"]))
            if cursor.rowcount != 1:
                raise JobLeaseLost(f"Worker lost ownership of job {job_id}")
            os.replace(staging, destination)
            await connection.execute(
                """INSERT INTO media_assets(organization_id,job_id,storage_key,mime_type,byte_size,sha256)
                   VALUES (%s,%s,%s,'image/png',%s,%s)
                   ON CONFLICT (organization_id,job_id) DO UPDATE SET
                   storage_key=EXCLUDED.storage_key,byte_size=EXCLUDED.byte_size,
                   sha256=EXCLUDED.sha256,created_at=now()""",
                (org_id, job_id, relative_key, destination.stat().st_size, digest.hexdigest()))
            await connection.execute(
                """INSERT INTO audit_logs(organization_id,actor_type,action,resource_type,
                   resource_id,request_id,result,metadata)
                   VALUES (%s,'worker','MEDIA_IMAGE_COMPLETED','background_job',%s,%s,
                   'success',jsonb_build_object('byte_size',%s,'sha256',%s))""",
                (org_id, job_id, job_id, destination.stat().st_size, digest.hexdigest()))
    except Exception as exc:
        staging.unlink(missing_ok=True)
        code = getattr(exc, "code", type(exc).__name__.upper())
        retryable = not isinstance(exc, (LocalModelUnavailable, ValueError, JobLeaseLost))
        await _fail_job(database, job, code, settings, "MEDIA_IMAGE_FAILED", retryable)
    finally:
        lease_task.cancel()
        await asyncio.gather(lease_task, return_exceptions=True)
