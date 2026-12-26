from __future__ import annotations

import hmac
import re
from uuid import UUID

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from pydantic import BaseModel, Field

from app.api.dependencies import current_principal, get_database
from app.core.database import Database
from app.core.security import Principal, hash_password, issue_access_token, verify_password

router = APIRouter(prefix="/api/v1/auth", tags=["authentication"])
_EMAIL = re.compile(r"^[^\s@]+@[^\s@]+\.[^\s@]+$")
_SLUG = re.compile(r"^[a-z0-9][a-z0-9-]{2,47}$")
ROLE_PERMISSIONS = {
    "owner": ["chat.use", "conversation.read", "conversation.write", "engines.admin",
              "accounting.read", "accounting.write", "accounting.approve", "sales.read", "sales.write", "sales.issue",
              "upgrades.propose", "upgrades.approve", "users.admin", "audit.read"],
}


class BootstrapRequest(BaseModel):
    organization_name: str = Field(min_length=2, max_length=120)
    organization_slug: str = Field(min_length=3, max_length=48)
    owner_email: str = Field(min_length=5, max_length=254)
    owner_display_name: str = Field(min_length=2, max_length=100)
    owner_password: str = Field(min_length=12, max_length=128)


class LoginRequest(BaseModel):
    organization_slug: str = Field(min_length=3, max_length=48)
    email: str = Field(min_length=5, max_length=254)
    password: str = Field(min_length=1, max_length=128)


def _token_response(request: Request, user_id: UUID, organization_id: UUID,
                    email: str, display_name: str) -> dict:
    settings = request.app.state.settings
    return {
        "access_token": issue_access_token(settings, user_id=user_id,
                                           organization_id=organization_id),
        "token_type": "Bearer",
        "expires_in": settings.jwt_ttl_minutes * 60,
        "user": {"id": str(user_id), "email": email, "display_name": display_name},
        "organization_id": str(organization_id),
    }


@router.post("/bootstrap", status_code=status.HTTP_201_CREATED)
async def bootstrap(
    body: BootstrapRequest,
    request: Request,
    x_bootstrap_token: str | None = Header(default=None),
    database: Database = Depends(get_database),
) -> dict:
    settings = request.app.state.settings
    if not settings.jwt_secret:
        raise HTTPException(status_code=503, detail="JWT signing is not configured")
    expected = settings.bootstrap_token
    if not expected or not x_bootstrap_token or not hmac.compare_digest(expected, x_bootstrap_token):
        raise HTTPException(status_code=403, detail="Bootstrap authorization failed")
    email, slug = body.owner_email.strip().lower(), body.organization_slug.strip().lower()
    if not _EMAIL.fullmatch(email) or not _SLUG.fullmatch(slug):
        raise HTTPException(status_code=422, detail="Invalid email or organization slug")
    try:
        password_hash = hash_password(body.owner_password)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc))

    async with database.connection() as connection:
        await connection.execute("SELECT pg_advisory_xact_lock(724190, 1)")
        count = await (await connection.execute("SELECT COUNT(*) AS n FROM organizations")).fetchone()
        if count["n"] != 0:
            raise HTTPException(status_code=409, detail="Initial bootstrap has already been completed")
        user = await (await connection.execute(
            """
            INSERT INTO users(email,display_name,password_hash)
            VALUES (%s,%s,%s) RETURNING id,email,display_name
            """, (email, body.owner_display_name.strip(), password_hash)
        )).fetchone()
        org = await (await connection.execute(
            "INSERT INTO organizations(name,slug) VALUES (%s,%s) RETURNING id",
            (body.organization_name.strip(), slug)
        )).fetchone()
        org_id = org["id"]
        # Tenant RLS is enabled on memberships, roles, role grants and audit logs.
        await connection.execute(
            "SELECT set_config('app.organization_id', %s, true)", (str(org_id),)
        )
        await connection.execute(
            "INSERT INTO organization_memberships(organization_id,user_id,role_key) VALUES (%s,%s,'owner')",
            (org_id, user["id"])
        )
        role = await (await connection.execute(
            """
            INSERT INTO organization_roles(organization_id,role_key,display_name,is_system_role)
            VALUES (%s,'owner','مالک سازمان',TRUE) RETURNING id
            """, (org_id,)
        )).fetchone()
        await connection.execute(
            """
            INSERT INTO membership_roles(organization_id,user_id,role_id)
            VALUES (%s,%s,%s)
            """, (org_id, user["id"], role["id"])
        )
        for permission in ROLE_PERMISSIONS["owner"]:
            await connection.execute(
                """
                INSERT INTO organization_role_permissions(organization_id,role_id,permission_key)
                VALUES (%s,%s,%s)
                """, (org_id, role["id"], permission)
            )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ORGANIZATION_BOOTSTRAPPED','organization',%s,
                    'success',jsonb_build_object('role','owner'))
            """, (org_id, user["id"], org_id)
        )
    return _token_response(request, user["id"], org_id, user["email"], user["display_name"])


@router.post("/login")
async def login(body: LoginRequest, request: Request,
                database: Database = Depends(get_database)) -> dict:
    if not request.app.state.settings.jwt_secret:
        raise HTTPException(status_code=503, detail="Authentication signing is not configured")
    email = body.email.strip().lower()
    if not _EMAIL.fullmatch(email):
        raise HTTPException(status_code=401, detail="Invalid credentials")
    async with database.connection() as connection:
        organization = await (await connection.execute(
            "SELECT id FROM organizations WHERE slug=%s",
            (body.organization_slug.strip().lower(),)
        )).fetchone()
        if organization is None:
            raise HTTPException(status_code=401, detail="Invalid credentials")
        org_id = organization["id"]
        await connection.execute("SELECT set_config('app.organization_id', %s, true)", (str(org_id),))
        user = await (await connection.execute(
            """
            SELECT u.id,u.email,u.display_name,u.password_hash
            FROM users u JOIN organization_memberships m
              ON m.user_id=u.id AND m.organization_id=%s AND m.is_active=TRUE
            WHERE lower(u.email)=lower(%s) AND u.is_active=TRUE
            """, (org_id, email)
        )).fetchone()
        if user is None or not user["password_hash"] or not verify_password(
            user["password_hash"], body.password
        ):
            raise HTTPException(status_code=401, detail="Invalid credentials")
    return _token_response(request, user["id"], org_id, user["email"], user["display_name"])


@router.get("/me")
async def me(principal: Principal = Depends(current_principal)) -> dict:
    return {
        "user": {"id": str(principal.user_id), "email": principal.email,
                 "display_name": principal.display_name},
        "organization_id": str(principal.organization_id),
        "permissions": sorted(principal.permissions),
    }
