from __future__ import annotations

import base64
import hashlib
import json
import re
import secrets
from datetime import datetime, timedelta, timezone
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal, hash_password

router = APIRouter(prefix="/api/v1/organization", tags=["organization-admin"])
_ROLE_KEY = re.compile(r"^[a-z][a-z0-9_-]{2,39}$")
_EMAIL = re.compile(r"^[^\s@]+@[^\s@]+\.[^\s@]+$")
_INVITE_TTL_HOURS = 72


class RoleCreate(BaseModel):
    role_key: str = Field(min_length=3, max_length=40)
    display_name: str = Field(min_length=2, max_length=80)
    permission_keys: list[str] = Field(min_length=1, max_length=32)


class InvitationCreate(BaseModel):
    email: str = Field(min_length=5, max_length=254)
    role_key: str = Field(min_length=3, max_length=40)


class InvitationAccept(BaseModel):
    token: str = Field(min_length=60, max_length=100)
    display_name: str = Field(min_length=2, max_length=100)
    password: str = Field(min_length=12, max_length=128)


class MemberRolesUpdate(BaseModel):
    role_keys: list[str] = Field(min_length=1, max_length=16)


def _token_digest(token: str) -> str:
    return hashlib.sha256(token.encode("ascii")).hexdigest()


def _new_invitation_token(organization_id: UUID) -> str:
    raw = organization_id.bytes + secrets.token_bytes(32)
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def _invitation_organization(token: str) -> UUID:
    try:
        if not re.fullmatch(r"[A-Za-z0-9_-]{64}", token):
            raise ValueError("Malformed invitation token")
        raw = base64.urlsafe_b64decode(token + "==")
        if len(raw) != 48:
            raise ValueError("Malformed invitation token")
        return UUID(bytes=raw[:16])
    except (ValueError, TypeError):
        raise HTTPException(status_code=400, detail="Invalid or expired invitation")


def _assert_permission_subset(requested: set[str], granted: frozenset[str]) -> None:
    if not requested or not requested.issubset(granted):
        raise HTTPException(status_code=403, detail="Cannot grant permissions you do not hold")


async def _role_by_key(connection, organization_id: UUID, role_key: str):
    return await (await connection.execute(
        """
        SELECT r.id,r.role_key,r.display_name,r.is_system_role,
               COALESCE(array_agg(rp.permission_key)
                 FILTER (WHERE rp.permission_key IS NOT NULL), ARRAY[]::text[]) AS permissions
        FROM organization_roles r
        LEFT JOIN organization_role_permissions rp
          ON rp.organization_id=r.organization_id AND rp.role_id=r.id
        WHERE r.organization_id=%s AND r.role_key=%s
        GROUP BY r.id
        """, (organization_id, role_key)
    )).fetchone()


@router.get("/roles")
async def list_roles(
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT r.role_key,r.display_name,r.is_system_role,
                   COALESCE(array_agg(rp.permission_key ORDER BY rp.permission_key)
                     FILTER (WHERE rp.permission_key IS NOT NULL), ARRAY[]::text[]) AS permissions
            FROM organization_roles r
            LEFT JOIN organization_role_permissions rp
              ON rp.organization_id=r.organization_id AND rp.role_id=r.id
            WHERE r.organization_id=%s
            GROUP BY r.id ORDER BY r.is_system_role DESC,r.display_name
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/roles", status_code=status.HTTP_201_CREATED)
async def create_role(
    body: RoleCreate,
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    key = body.role_key.strip().lower()
    if not _ROLE_KEY.fullmatch(key) or key == "owner":
        raise HTTPException(status_code=422, detail="Invalid or reserved role key")
    permissions = set(body.permission_keys)
    if len(permissions) != len(body.permission_keys):
        raise HTTPException(status_code=422, detail="Duplicate permissions are not allowed")
    _assert_permission_subset(permissions, principal.permissions)
    async with database.connection(principal.organization_id) as connection:
        known = await (await connection.execute(
            "SELECT permission_key FROM permissions WHERE permission_key = ANY(%s)",
            (list(permissions),)
        )).fetchall()
        if {row["permission_key"] for row in known} != permissions:
            raise HTTPException(status_code=422, detail="Unknown permission key")
        try:
            role = await (await connection.execute(
                """
                INSERT INTO organization_roles(organization_id,role_key,display_name)
                VALUES (%s,%s,%s) RETURNING id,role_key,display_name
                """, (principal.organization_id,key,body.display_name.strip())
            )).fetchone()
        except Exception as exc:
            if getattr(exc, "sqlstate", None) == "23505":
                raise HTTPException(status_code=409, detail="Role key already exists")
            raise
        for permission in sorted(permissions):
            await connection.execute(
                """
                INSERT INTO organization_role_permissions(organization_id,role_id,permission_key)
                VALUES (%s,%s,%s)
                """, (principal.organization_id,role["id"],permission)
            )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ORGANIZATION_ROLE_CREATED','role',%s,'success',
                    jsonb_build_object('role_key',%s,'permission_count',%s))
            """, (principal.organization_id,principal.user_id,role["id"],key,len(permissions))
        )
    return {"role_key": role["role_key"],"display_name": role["display_name"],
            "permissions": sorted(permissions)}


@router.get("/members")
async def list_members(
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT u.id,u.email,u.display_name,m.is_active,m.role_key AS legacy_role,
                   COALESCE(array_agg(DISTINCT r.role_key)
                     FILTER (WHERE r.role_key IS NOT NULL), ARRAY[]::text[]) AS roles,
                   m.created_at
            FROM organization_memberships m
            JOIN users u ON u.id=m.user_id
            LEFT JOIN membership_roles mr
              ON mr.organization_id=m.organization_id AND mr.user_id=m.user_id
            LEFT JOIN organization_roles r
              ON r.organization_id=mr.organization_id AND r.id=mr.role_id
            WHERE m.organization_id=%s
            GROUP BY u.id,m.is_active,m.role_key,m.created_at
            ORDER BY u.email
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/invitations", status_code=status.HTTP_201_CREATED)
async def create_invitation(
    body: InvitationCreate,
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    email = body.email.strip().lower()
    if not _EMAIL.fullmatch(email):
        raise HTTPException(status_code=422, detail="Invalid email")
    token = _new_invitation_token(principal.organization_id)
    expires_at = datetime.now(timezone.utc) + timedelta(hours=_INVITE_TTL_HOURS)
    async with database.connection(principal.organization_id) as connection:
        role = await _role_by_key(connection, principal.organization_id, body.role_key.strip().lower())
        if role is None or role["role_key"] == "owner" or role["is_system_role"]:
            raise HTTPException(status_code=422, detail="Role cannot be assigned by invitation")
        _assert_permission_subset(set(role["permissions"]), principal.permissions)
        existing = await (await connection.execute(
            """
            SELECT 1 FROM organization_memberships m JOIN users u ON u.id=m.user_id
            WHERE m.organization_id=%s AND lower(u.email)=lower(%s) AND m.is_active=TRUE
            """, (principal.organization_id,email)
        )).fetchone()
        if existing:
            raise HTTPException(status_code=409, detail="User is already an active member")
        await connection.execute(
            "SELECT pg_advisory_xact_lock(hashtext(%s), hashtext(%s))",
            (str(principal.organization_id), email),
        )
        await connection.execute(
            """
            UPDATE organization_invitations SET expires_at=now()
            WHERE organization_id=%s AND lower(email)=lower(%s)
              AND accepted_at IS NULL AND expires_at>now()
            """, (principal.organization_id,email)
        )
        invitation = await (await connection.execute(
            """
            INSERT INTO organization_invitations(
                organization_id,email,role_id,token_hash,created_by,expires_at
            ) VALUES (%s,%s,%s,%s,%s,%s) RETURNING id
            """, (principal.organization_id,email,role["id"],_token_digest(token),
                  principal.user_id,expires_at)
        )).fetchone()
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ORGANIZATION_INVITATION_CREATED','invitation',%s,
                    'success',jsonb_build_object('email',%s,'role_key',%s))
            """, (principal.organization_id,principal.user_id,invitation["id"],email,role["role_key"])
        )
    # The bearer token is returned once for delivery through the organization's
    # approved channel; it is never stored in plaintext or written to audit logs.
    return {"invitation_id": str(invitation["id"]), "email": email,
            "role_key": role["role_key"], "token": token, "expires_at": expires_at}


@router.post("/invitations/accept", status_code=status.HTTP_201_CREATED)
async def accept_invitation(
    body: InvitationAccept,
    database: Database = Depends(get_database),
) -> dict:
    organization_id = _invitation_organization(body.token)
    try:
        password_hash = hash_password(body.password)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc))
    async with database.connection(organization_id) as connection:
        invite = await (await connection.execute(
            """
            SELECT i.id,i.email,i.role_id,i.expires_at,i.accepted_at,o.slug
            FROM organization_invitations i
            JOIN organizations o ON o.id=i.organization_id
            WHERE i.organization_id=%s AND i.token_hash=%s
            FOR UPDATE OF i
            """, (organization_id,_token_digest(body.token))
        )).fetchone()
        if invite is None or invite["accepted_at"] is not None or invite["expires_at"] <= datetime.now(timezone.utc):
            raise HTTPException(status_code=400, detail="Invalid or expired invitation")
        user = await (await connection.execute(
            """
            INSERT INTO users(email,display_name,password_hash)
            VALUES (%s,%s,%s)
            ON CONFLICT (email) DO NOTHING
            RETURNING id,email,display_name,password_hash,is_active
            """, (invite["email"],body.display_name.strip(),password_hash)
        )).fetchone()
        if user is None:
            user = await (await connection.execute(
                "SELECT id,email,display_name,password_hash,is_active FROM users WHERE lower(email)=lower(%s) FOR UPDATE",
                (invite["email"],)
            )).fetchone()
            if user is None or not user["is_active"]:
                raise HTTPException(status_code=409, detail="Existing account cannot accept this invitation")
            if user["password_hash"] is None:
                await connection.execute(
                    "UPDATE users SET password_hash=%s WHERE id=%s",
                    (password_hash,user["id"])
                )
        membership = await (await connection.execute(
            "SELECT is_active FROM organization_memberships WHERE organization_id=%s AND user_id=%s FOR UPDATE",
            (organization_id,user["id"])
        )).fetchone()
        if membership and membership["is_active"]:
            raise HTTPException(status_code=409, detail="User is already an active member")
        await connection.execute(
            """
            INSERT INTO organization_memberships(organization_id,user_id,role_key,is_active)
            VALUES (%s,%s,'member',TRUE)
            ON CONFLICT (organization_id,user_id)
            DO UPDATE SET is_active=TRUE,role_key='member'
            """, (organization_id,user["id"])
        )
        await connection.execute(
            "DELETE FROM membership_roles WHERE organization_id=%s AND user_id=%s",
            (organization_id,user["id"])
        )
        await connection.execute(
            """
            INSERT INTO membership_roles(organization_id,user_id,role_id)
            VALUES (%s,%s,%s)
            """, (organization_id,user["id"],invite["role_id"])
        )
        await connection.execute(
            "UPDATE organization_invitations SET accepted_at=now() WHERE id=%s",
            (invite["id"],)
        )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ORGANIZATION_INVITATION_ACCEPTED','membership',%s,
                    'success',jsonb_build_object('email',%s))
            """, (organization_id,user["id"],user["id"],invite["email"])
        )
    return {"accepted": True, "organization_slug": invite["slug"],
            "user": {"id": str(user["id"]), "email": user["email"],
                     "display_name": user["display_name"]}}


@router.put("/members/{user_id}/roles")
async def replace_member_roles(
    user_id: UUID,
    body: MemberRolesUpdate,
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    if user_id == principal.user_id:
        raise HTTPException(status_code=409, detail="Changing your own roles is not allowed")
    role_keys = set(body.role_keys)
    if len(role_keys) != len(body.role_keys):
        raise HTTPException(status_code=422, detail="Duplicate roles are not allowed")
    async with database.connection(principal.organization_id) as connection:
        member = await (await connection.execute(
            """
            SELECT role_key,is_active FROM organization_memberships
            WHERE organization_id=%s AND user_id=%s FOR UPDATE
            """, (principal.organization_id,user_id)
        )).fetchone()
        if member is None or not member["is_active"] or member["role_key"] == "owner":
            raise HTTPException(status_code=404, detail="Editable active member not found")
        roles = await (await connection.execute(
            """
            SELECT r.id,r.role_key,r.is_system_role,
                   COALESCE(array_agg(rp.permission_key)
                     FILTER (WHERE rp.permission_key IS NOT NULL), ARRAY[]::text[]) AS permissions
            FROM organization_roles r
            LEFT JOIN organization_role_permissions rp
              ON rp.organization_id=r.organization_id AND rp.role_id=r.id
            WHERE r.organization_id=%s AND r.role_key=ANY(%s)
            GROUP BY r.id
            """, (principal.organization_id,list(role_keys))
        )).fetchall()
        if len(roles) != len(role_keys) or any(r["is_system_role"] or r["role_key"] == "owner" for r in roles):
            raise HTTPException(status_code=422, detail="Unknown or protected role")
        combined = {permission for role in roles for permission in role["permissions"]}
        _assert_permission_subset(combined, principal.permissions)
        await connection.execute(
            "DELETE FROM membership_roles WHERE organization_id=%s AND user_id=%s",
            (principal.organization_id,user_id)
        )
        for role in roles:
            await connection.execute(
                "INSERT INTO membership_roles(organization_id,user_id,role_id) VALUES (%s,%s,%s)",
                (principal.organization_id,user_id,role["id"])
            )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ORGANIZATION_MEMBER_ROLES_REPLACED','membership',%s,
                    'success',jsonb_build_object('roles',%s::jsonb))
            """, (principal.organization_id,principal.user_id,user_id,
                  json.dumps(sorted(role_keys)))
        )
    return {"user_id": str(user_id), "roles": sorted(role_keys)}


@router.post("/members/{user_id}/deactivate")
async def deactivate_member(
    user_id: UUID,
    principal: Principal = Depends(require_permissions("users.admin")),
    database: Database = Depends(get_database),
) -> dict:
    if user_id == principal.user_id:
        raise HTTPException(status_code=409, detail="You cannot deactivate your own account")
    async with database.connection(principal.organization_id) as connection:
        member = await (await connection.execute(
            """
            SELECT role_key,is_active FROM organization_memberships
            WHERE organization_id=%s AND user_id=%s FOR UPDATE
            """, (principal.organization_id,user_id)
        )).fetchone()
        if member is None or member["role_key"] == "owner":
            raise HTTPException(status_code=404, detail="Member not found")
        await connection.execute(
            "UPDATE organization_memberships SET is_active=FALSE WHERE organization_id=%s AND user_id=%s",
            (principal.organization_id,user_id)
        )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result)
            VALUES (%s,%s,'user','ORGANIZATION_MEMBER_DEACTIVATED','membership',%s,'success')
            """, (principal.organization_id,principal.user_id,user_id)
        )
    return {"user_id": str(user_id), "active": False}
