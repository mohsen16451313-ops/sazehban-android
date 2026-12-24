from __future__ import annotations

from fastapi import APIRouter, Depends, Query

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal

router = APIRouter(prefix="/api/v1/audit", tags=["audit"])


@router.get("")
async def list_audit_events(
    limit: int = Query(default=50, ge=1, le=100),
    before_id: int | None = Query(default=None, gt=0),
    principal: Principal = Depends(require_permissions("audit.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        if before_id is None:
            rows = await (await connection.execute(
                """
                SELECT id,actor_user_id,actor_type,action,resource_type,resource_id,
                       request_id,result,metadata,created_at
                FROM audit_logs WHERE organization_id=%s
                ORDER BY id DESC LIMIT %s
                """, (principal.organization_id, limit)
            )).fetchall()
        else:
            rows = await (await connection.execute(
                """
                SELECT id,actor_user_id,actor_type,action,resource_type,resource_id,
                       request_id,result,metadata,created_at
                FROM audit_logs WHERE organization_id=%s AND id<%s
                ORDER BY id DESC LIMIT %s
                """, (principal.organization_id, before_id, limit)
            )).fetchall()
    return {"items": rows, "next_before_id": rows[-1]["id"] if len(rows) == limit else None}
