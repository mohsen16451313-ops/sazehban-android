from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Any
from uuid import UUID

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

from app.core.config import Settings


_password_hasher = PasswordHasher(time_cost=3, memory_cost=65536, parallelism=2)


@dataclass(frozen=True)
class Principal:
    user_id: UUID
    organization_id: UUID
    email: str
    display_name: str
    permissions: frozenset[str]


def hash_password(password: str) -> str:
    if len(password) < 12:
        raise ValueError("Password must contain at least 12 characters")
    return _password_hasher.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    try:
        return _password_hasher.verify(password_hash, password)
    except (VerifyMismatchError, VerificationError, InvalidHashError, TypeError):
        return False


def issue_access_token(settings: Settings, *, user_id: UUID, organization_id: UUID) -> str:
    if not settings.jwt_secret:
        raise RuntimeError("JWT signing is not configured")
    now = datetime.now(timezone.utc)
    claims: dict[str, Any] = {
        "sub": str(user_id), "org": str(organization_id),
        "iat": now, "exp": now + timedelta(minutes=settings.jwt_ttl_minutes),
        "iss": settings.jwt_issuer, "aud": settings.jwt_audience,
        "typ": "access",
    }
    return jwt.encode(claims, settings.jwt_secret, algorithm="HS256")


def decode_access_token(settings: Settings, token: str) -> tuple[UUID, UUID]:
    if not settings.jwt_secret:
        raise RuntimeError("JWT signing is not configured")
    claims = jwt.decode(
        token, settings.jwt_secret, algorithms=["HS256"],
        issuer=settings.jwt_issuer, audience=settings.jwt_audience,
        options={"require": ["sub", "org", "exp", "iat", "iss", "aud"]},
    )
    if claims.get("typ") != "access":
        raise jwt.InvalidTokenError("Wrong token type")
    return UUID(claims["sub"]), UUID(claims["org"])
