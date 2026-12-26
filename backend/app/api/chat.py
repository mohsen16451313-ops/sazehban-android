from __future__ import annotations

from uuid import UUID, uuid4
from typing import Literal

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from pydantic import BaseModel, Field
from psycopg.types.json import Jsonb

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal

router = APIRouter(prefix="/api/v1", tags=["conversations"])


class ConversationCreate(BaseModel):
    title: str = Field(default="", max_length=160)


class ChatRequest(BaseModel):
    content: str = Field(min_length=1, max_length=20000)
    task_type: Literal["text", "code"] = "text"
    conversation_id: UUID | None = None
    idempotency_key: str | None = Field(default=None, min_length=8, max_length=100)
    max_cost_minor: int | None = Field(default=None, ge=0)
    max_output_tokens: int | None = Field(default=None, ge=128, le=32768)


@router.get("/conversations")
async def list_conversations(
    limit: int = Query(default=30, ge=1, le=100),
    principal: Principal = Depends(require_permissions("conversation.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,title,created_at,updated_at FROM conversations
            WHERE organization_id=%s AND owner_user_id=%s
            ORDER BY updated_at DESC LIMIT %s
            """, (principal.organization_id, principal.user_id, limit)
        )).fetchall()
    return {"items": rows}


@router.post("/conversations", status_code=status.HTTP_201_CREATED)
async def create_conversation(
    body: ConversationCreate,
    principal: Principal = Depends(require_permissions("conversation.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """
            INSERT INTO conversations(organization_id,owner_user_id,title)
            VALUES (%s,%s,%s) RETURNING id,title,created_at,updated_at
            """, (principal.organization_id, principal.user_id, body.title.strip())
        )).fetchone()
    return row


@router.get("/conversations/{conversation_id}/messages")
async def list_messages(
    conversation_id: UUID,
    limit: int = Query(default=100, ge=1, le=200),
    principal: Principal = Depends(require_permissions("conversation.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        owner = await (await connection.execute(
            "SELECT owner_user_id FROM conversations WHERE organization_id=%s AND id=%s",
            (principal.organization_id, conversation_id)
        )).fetchone()
        if owner is None:
            raise HTTPException(status_code=404, detail="Conversation not found")
        if owner["owner_user_id"] != principal.user_id and "users.admin" not in principal.permissions:
            raise HTTPException(status_code=403, detail="Conversation access denied")
        rows = await (await connection.execute(
            """
            SELECT id,role_key,content,metadata,created_at
            FROM conversation_messages WHERE organization_id=%s AND conversation_id=%s
            ORDER BY created_at,id LIMIT %s
            """, (principal.organization_id, conversation_id, limit)
        )).fetchall()
    return {"items": rows}


@router.post("/ai/chat", status_code=status.HTTP_202_ACCEPTED)
async def enqueue_chat(
    request: Request,
    body: ChatRequest,
    principal: Principal = Depends(require_permissions("chat.use", "conversation.write")),
    database: Database = Depends(get_database),
) -> dict:
    settings = request.app.state.settings
    max_cost = body.max_cost_minor if body.max_cost_minor is not None else settings.max_request_cost_minor
    max_tokens = body.max_output_tokens if body.max_output_tokens is not None else settings.max_output_tokens
    if max_cost > settings.max_request_cost_minor or max_tokens > settings.max_output_tokens:
        raise HTTPException(status_code=422, detail="Requested budget exceeds server limits")
    if not body.content.strip():
        raise HTTPException(status_code=422, detail="Message cannot be empty")

    idem = body.idempotency_key or str(uuid4())
    conversation_id = body.conversation_id
    async with database.connection(principal.organization_id) as connection:
        # Serialize requests sharing the same idempotency key before creating a conversation.
        await connection.execute(
            "SELECT pg_advisory_xact_lock(hashtext(%s), hashtext(%s))",
            (str(principal.organization_id), idem),
        )
        previous = await (await connection.execute(
            """
            SELECT id,status,payload FROM background_jobs
            WHERE organization_id=%s AND idempotency_key=%s
            """, (principal.organization_id, idem)
        )).fetchone()
        if previous is not None:
            old_payload = previous["payload"]
            same_request = (
                old_payload.get("content") == body.content
                and old_payload.get("task_type", "text") == body.task_type
                and old_payload.get("max_cost_minor") == max_cost
                and old_payload.get("max_output_tokens") == max_tokens
                and (body.conversation_id is None
                     or old_payload.get("conversation_id") == str(body.conversation_id))
            )
            if not same_request:
                raise HTTPException(status_code=409, detail="Idempotency key already used")
            return {
                "job_id": str(previous["id"]),
                "conversation_id": previous["payload"]["conversation_id"],
                "status": previous["status"], "idempotent_replay": True,
            }
        if conversation_id is None:
            row = await (await connection.execute(
                """
                INSERT INTO conversations(organization_id,owner_user_id,title)
                VALUES (%s,%s,%s) RETURNING id
                """, (principal.organization_id, principal.user_id, body.content[:72])
            )).fetchone()
            conversation_id = row["id"]
        else:
            row = await (await connection.execute(
                "SELECT owner_user_id FROM conversations WHERE organization_id=%s AND id=%s",
                (principal.organization_id, conversation_id)
            )).fetchone()
            if row is None:
                raise HTTPException(status_code=404, detail="Conversation not found")
            if row["owner_user_id"] != principal.user_id and "users.admin" not in principal.permissions:
                raise HTTPException(status_code=403, detail="Conversation access denied")

        payload = {
            "conversation_id": str(conversation_id), "user_id": str(principal.user_id),
            "content": body.content, "task_type": body.task_type,
            "max_cost_minor": max_cost,
            "max_output_tokens": max_tokens,
        }
        inserted = await (await connection.execute(
            """
            INSERT INTO background_jobs(organization_id,job_type,status,idempotency_key,payload)
            VALUES (%s,'ai_chat','queued',%s,%s)
            ON CONFLICT (organization_id,idempotency_key) DO NOTHING
            RETURNING id,status,created_at
            """, (principal.organization_id, idem, Jsonb(payload))
        )).fetchone()
        if inserted is None:
            existing = await (await connection.execute(
                """
                SELECT id,status,payload FROM background_jobs
                WHERE organization_id=%s AND idempotency_key=%s
                """, (principal.organization_id, idem)
            )).fetchone()
            old_payload = existing["payload"] if existing else {}
            same_request = (
                old_payload.get("content") == body.content
                and old_payload.get("task_type", "text") == body.task_type
                and old_payload.get("max_cost_minor") == max_cost
                and old_payload.get("max_output_tokens") == max_tokens
                and (body.conversation_id is None
                     or old_payload.get("conversation_id") == str(body.conversation_id))
            )
            if not same_request:
                raise HTTPException(status_code=409, detail="Idempotency key already used")
            return {
                "job_id": str(existing["id"]),
                "conversation_id": existing["payload"]["conversation_id"],
                "status": existing["status"], "idempotent_replay": True,
            }

        await connection.execute(
            """
            INSERT INTO conversation_messages(
                organization_id,conversation_id,role_key,content,metadata
            ) VALUES (%s,%s,'user',%s,jsonb_build_object('job_id',%s::text))
            """, (principal.organization_id, conversation_id, body.content, str(inserted["id"]))
        )
        await connection.execute(
            "UPDATE conversations SET updated_at=now() WHERE organization_id=%s AND id=%s",
            (principal.organization_id, conversation_id)
        )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,request_id,result,metadata)
            VALUES (%s,%s,'user','AI_CHAT_ENQUEUED','background_job',%s,%s,
                    'success',jsonb_build_object('task',%s))
            """, (principal.organization_id, principal.user_id, inserted["id"], inserted["id"], body.task_type)
        )
    return {
        "job_id": str(inserted["id"]), "conversation_id": str(conversation_id),
        "status": "queued", "idempotent_replay": False,
    }


@router.get("/jobs/{job_id}")
async def get_job(
    job_id: UUID,
    principal: Principal = Depends(require_permissions("chat.use")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """
            SELECT id,job_type,status,attempts,last_error,created_at,completed_at,
                   payload->>'conversation_id' AS conversation_id
            FROM background_jobs WHERE organization_id=%s AND id=%s
            """, (principal.organization_id, job_id)
        )).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="Job not found")
    if row["last_error"]:
        row["last_error"] = "پردازش درخواست انجام نشد؛ جزئیات فنی در گزارش مدیر سیستم ثبت شده است."
    return row
