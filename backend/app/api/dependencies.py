from __future__ import annotations

from typing import Callable
from uuid import UUID

import jwt
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.core.database import Database
from app.core.security import Principal, decode_access_token


_bearer = HTTPBearer(auto_error=False)


def get_database(request: Request) -> Database:
    database = getattr(request.app.state, "database", None)
    if database is None:
        raise HTTPException(status_code=503, detail="Database is not configured")
    return database


def get_settings(request: Request):
    return request.app.state.settings


async def current_principal(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(_bearer),
    database: Database = Depends(get_database),
) -> Principal:
    settings = get_settings(request)
    if credentials is None or credentials.scheme.lower() != "bearer":
        raise HTTPException(status_code=401, detail="Authentication required",
                            headers={"WWW-Authenticate": "Bearer"})
    try:
        user_id, organization_id = decode_access_token(settings, credentials.credentials)
    except (jwt.PyJWTError, ValueError, RuntimeError):
        raise HTTPException(status_code=401, detail="Invalid or expired access token",
                            headers={"WWW-Authenticate": "Bearer"})

    async with database.connection(organization_id) as connection:
        row = await (await connection.execute(
            """
            SELECT u.id, u.email, u.display_name
            FROM users u
            JOIN organization_memberships m
              ON m.user_id = u.id AND m.organization_id = %s
            WHERE u.id = %s AND u.is_active = TRUE AND m.is_active = TRUE
            """,
            (organization_id, user_id),
        )).fetchone()
        if row is None:
            raise HTTPException(status_code=401, detail="Active organization membership required")
        permission_rows = await (await connection.execute(
            """
            SELECT DISTINCT rp.permission_key
            FROM membership_roles mr
            JOIN organization_role_permissions rp
              ON rp.organization_id = mr.organization_id AND rp.role_id = mr.role_id
            WHERE mr.organization_id = %s AND mr.user_id = %s
            """,
            (organization_id, user_id),
        )).fetchall()
    return Principal(
        user_id=row["id"], organization_id=organization_id,
        email=row["email"], display_name=row["display_name"],
        permissions=frozenset(item["permission_key"] for item in permission_rows),
    )


def require_permissions(*required: str) -> Callable:
    async def dependency(principal: Principal = Depends(current_principal)) -> Principal:
        missing = set(required) - principal.permissions
        if missing:
            raise HTTPException(status_code=403, detail="Insufficient permissions")
        return principal
    return dependency
