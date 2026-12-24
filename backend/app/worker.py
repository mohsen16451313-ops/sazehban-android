from __future__ import annotations

import asyncio
import logging
import socket
from uuid import UUID, uuid4

from psycopg.types.json import Jsonb

from app.ai.providers import configured_engines
from app.ai.router import EngineRequest, EngineRouter, TaskType
from app.core.config import get_settings
from app.core.database import Database

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("sazehban.worker")


class MemoryAudit:
    def __init__(self):
        self.events = []

    async def record(self, event):
        self.events.append(event)


async def claim_one(database: Database, organization_id: UUID, worker_id: str):
    async with database.connection(organization_id) as connection:
        row = await (await connection.execute(
            """
            SELECT id,organization_id,payload,attempts
            FROM background_jobs
            WHERE organization_id=%s
              AND ((status='queued' AND available_at<=now())
                OR (status='running' AND (locked_at IS NULL OR locked_at < now() - interval '5 minutes')))
            ORDER BY available_at,created_at
            LIMIT 1 FOR UPDATE SKIP LOCKED
            """, (organization_id,)
        )).fetchone()
        if row is None:
            return None
        await connection.execute(
            """
            UPDATE background_jobs
            SET status='running',attempts=attempts+1,locked_at=now(),
                worker_id=%s,last_error=NULL
            WHERE organization_id=%s AND id=%s
            """, (worker_id, organization_id, row["id"])
        )
        row["attempts"] += 1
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


async def process_job(database: Database, job: dict, settings):
    org_id, job_id, payload = job["organization_id"], job["id"], job["payload"]
    audit = MemoryAudit()
    engines = configured_engines(settings.providers) if settings.external_ai_enabled else []
    result = None
    error_code = "NO_PROVIDER_CONFIGURED" if settings.external_ai_enabled else "EXTERNAL_AI_DISABLED"
    if engines:
        router = EngineRouter(engines, audit, max_concurrency=2)
        try:
            async with database.connection(org_id) as connection:
                history_rows = await (await connection.execute(
                    """
                    SELECT role_key,content FROM conversation_messages
                    WHERE organization_id=%s AND conversation_id=%s
                      AND role_key IN ('user','assistant')
                    ORDER BY created_at DESC,id DESC LIMIT 12
                    """,
                    (org_id, UUID(payload["conversation_id"])),
                )).fetchall()
            history = tuple(
                {"role": row["role_key"], "content": row["content"][:3000]}
                for row in reversed(history_rows)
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
                UPDATE background_jobs SET status='succeeded',completed_at=now(),
                    locked_at=NULL,worker_id=NULL,last_error=NULL
                WHERE organization_id=%s AND id=%s
                """, (org_id, job_id)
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
                     and error_code not in {"NO_PROVIDER_CONFIGURED", "EXTERNAL_AI_DISABLED"})
            await connection.execute(
                """
                UPDATE background_jobs
                SET status=%s,
                    available_at=CASE WHEN %s THEN now()+make_interval(secs => %s) ELSE available_at END,
                    completed_at=CASE WHEN %s THEN NULL ELSE now() END,
                    locked_at=NULL,worker_id=NULL,last_error=%s
                WHERE organization_id=%s AND id=%s
                """,
                ("queued" if retry else "failed", retry, min(300, 2 ** job["attempts"]),
                 retry, error_code or "PROCESSING_FAILED", org_id, job_id)
            )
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
                job = await claim_one(database, item["id"], worker_id)
                if job:
                    processed = True
                    await process_job(database, job, settings)
            if not processed:
                await asyncio.sleep(settings.worker_poll_seconds)
    finally:
        await database.close()


if __name__ == "__main__":
    asyncio.run(run_worker())
