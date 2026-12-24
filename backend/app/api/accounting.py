from __future__ import annotations

import re
from datetime import date
from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, Field, field_validator, model_validator

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal

router = APIRouter(prefix="/api/v1/accounting", tags=["accounting"])
_CODE = re.compile(r"^[A-Za-z0-9._-]{1,32}$")
_MAX_MINOR = 9_223_372_036_854_775_807


class AccountCreate(BaseModel):
    code: str = Field(min_length=1, max_length=32)
    name: str = Field(min_length=2, max_length=120)
    account_type: Literal["asset", "liability", "equity", "revenue", "expense"]
    parent_id: UUID | None = None

    @field_validator("code")
    @classmethod
    def validate_code(cls, value: str) -> str:
        value = value.strip()
        if not _CODE.fullmatch(value):
            raise ValueError("Invalid account code")
        return value


class JournalLineInput(BaseModel):
    account_id: UUID
    description: str = Field(default="", max_length=240)
    debit_minor: int = Field(default=0, ge=0, le=_MAX_MINOR)
    credit_minor: int = Field(default=0, ge=0, le=_MAX_MINOR)

    @model_validator(mode="after")
    def validate_one_side(self):
        if (self.debit_minor > 0) == (self.credit_minor > 0):
            raise ValueError("Each journal line must have either debit or credit, not both")
        return self


class JournalCreate(BaseModel):
    entry_date: date
    description: str = Field(min_length=2, max_length=500)
    currency_code: str = Field(pattern=r"^[A-Z]{3}$")
    lines: list[JournalLineInput] = Field(min_length=2, max_length=200)

    @model_validator(mode="after")
    def validate_balanced(self):
        debit = sum(line.debit_minor for line in self.lines)
        credit = sum(line.credit_minor for line in self.lines)
        if debit != credit:
            raise ValueError("Journal entry must balance exactly in minor currency units")
        if debit <= 0:
            raise ValueError("Journal entry amount must be greater than zero")
        return self


def _validate_period(date_from: date, date_to: date) -> None:
    if date_from > date_to:
        raise HTTPException(status_code=422, detail="date_from must not be after date_to")


@router.get("/accounts")
async def list_accounts(
    principal: Principal = Depends(require_permissions("accounting.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,code,name,account_type,parent_id,is_active
            FROM accounts WHERE organization_id=%s
            ORDER BY code
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/accounts", status_code=status.HTTP_201_CREATED)
async def create_account(
    body: AccountCreate,
    principal: Principal = Depends(require_permissions("accounting.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        if body.parent_id is not None:
            parent = await (await connection.execute(
                "SELECT id FROM accounts WHERE organization_id=%s AND id=%s AND is_active=TRUE",
                (principal.organization_id,body.parent_id)
            )).fetchone()
            if parent is None:
                raise HTTPException(status_code=422, detail="Parent account not found or inactive")
        try:
            row = await (await connection.execute(
                """
                INSERT INTO accounts(organization_id,code,name,account_type,parent_id)
                VALUES (%s,%s,%s,%s,%s)
                RETURNING id,code,name,account_type,parent_id,is_active
                """, (principal.organization_id,body.code,body.name.strip(),
                      body.account_type,body.parent_id)
            )).fetchone()
        except Exception as exc:
            if getattr(exc,"sqlstate",None) == "23505":
                raise HTTPException(status_code=409, detail="Account code already exists")
            raise
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','ACCOUNT_CREATED','account',%s,'success',
                    jsonb_build_object('code',%s,'account_type',%s))
            """, (principal.organization_id,principal.user_id,row["id"],body.code,body.account_type)
        )
    return row


@router.post("/journal-entries", status_code=status.HTTP_201_CREATED)
async def create_journal_entry(
    body: JournalCreate,
    principal: Principal = Depends(require_permissions("accounting.write")),
    database: Database = Depends(get_database),
) -> dict:
    account_ids = list({line.account_id for line in body.lines})
    async with database.connection(principal.organization_id) as connection:
        await connection.execute(
            "SELECT pg_advisory_xact_lock(hashtext(%s), hashtext(%s))",
            (str(principal.organization_id),"journal-entry-number")
        )
        accounts = await (await connection.execute(
            """
            SELECT id FROM accounts
            WHERE organization_id=%s AND id=ANY(%s) AND is_active=TRUE
            """, (principal.organization_id,account_ids)
        )).fetchall()
        if {row["id"] for row in accounts} != set(account_ids):
            raise HTTPException(status_code=422, detail="Every line must reference an active account in this organization")
        number_row = await (await connection.execute(
            "SELECT COALESCE(MAX(entry_number),0)+1 AS next_number FROM journal_entries WHERE organization_id=%s",
            (principal.organization_id,)
        )).fetchone()
        header = await (await connection.execute(
            """
            INSERT INTO journal_entries(
                organization_id,entry_number,entry_date,description,currency_code,created_by
            ) VALUES (%s,%s,%s,%s,%s,%s)
            RETURNING id,entry_number,entry_date,description,currency_code,status,created_at
            """, (principal.organization_id,number_row["next_number"],body.entry_date,
                  body.description.strip(),body.currency_code,principal.user_id)
        )).fetchone()
        for line in body.lines:
            await connection.execute(
                """
                INSERT INTO journal_lines(
                    organization_id,entry_id,account_id,description,
                    debit_minor,credit_minor,currency_code
                ) VALUES (%s,%s,%s,%s,%s,%s,%s)
                """, (principal.organization_id,header["id"],line.account_id,
                      line.description.strip(),line.debit_minor,line.credit_minor,
                      body.currency_code)
            )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','JOURNAL_ENTRY_CREATED','journal_entry',%s,
                    'success',jsonb_build_object('entry_number',%s,'line_count',%s))
            """, (principal.organization_id,principal.user_id,header["id"],
                  header["entry_number"],len(body.lines))
        )
    return header


@router.get("/journal-entries")
async def list_journal_entries(
    limit: int = Query(default=50, ge=1, le=200),
    principal: Principal = Depends(require_permissions("accounting.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,entry_number,entry_date,description,currency_code,status,
                   created_by,approved_by,created_at,posted_at
            FROM journal_entries WHERE organization_id=%s
            ORDER BY entry_date DESC,entry_number DESC LIMIT %s
            """, (principal.organization_id,limit)
        )).fetchall()
    return {"items": rows}


@router.post("/journal-entries/{entry_id}/post")
async def post_journal_entry(
    entry_id: UUID,
    principal: Principal = Depends(require_permissions("accounting.approve")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        entry = await (await connection.execute(
            """
            SELECT id,entry_number,status,created_by
            FROM journal_entries WHERE organization_id=%s AND id=%s FOR UPDATE
            """, (principal.organization_id,entry_id)
        )).fetchone()
        if entry is None:
            raise HTTPException(status_code=404, detail="Journal entry not found")
        if entry["status"] != "draft":
            raise HTTPException(status_code=409, detail="Only draft journal entries can be posted")
        if entry["created_by"] == principal.user_id:
            raise HTTPException(status_code=403, detail="Independent approval is required; creator cannot approve their own entry")
        await connection.execute(
            """
            UPDATE journal_entries
            SET status='posted',approved_by=%s,posted_at=now()
            WHERE organization_id=%s AND id=%s
            """, (principal.user_id,principal.organization_id,entry_id)
        )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','JOURNAL_ENTRY_POSTED','journal_entry',%s,
                    'success',jsonb_build_object('entry_number',%s))
            """, (principal.organization_id,principal.user_id,entry_id,entry["entry_number"])
        )
    return {"id": str(entry_id), "status": "posted", "approved_by": str(principal.user_id)}


@router.get("/reports/trial-balance")
async def trial_balance(
    currency_code: str = Query(pattern=r"^[A-Z]{3}$"),
    as_of: date | None = None,
    principal: Principal = Depends(require_permissions("accounting.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT a.id,a.code,a.name,a.account_type,
              COALESCE(SUM(l.debit_minor) FILTER (WHERE e.id IS NOT NULL),0)::bigint AS debit_minor,
              COALESCE(SUM(l.credit_minor) FILTER (WHERE e.id IS NOT NULL),0)::bigint AS credit_minor
            FROM accounts a
            LEFT JOIN journal_lines l
              ON l.organization_id=a.organization_id AND l.account_id=a.id
            LEFT JOIN journal_entries e
              ON e.organization_id=l.organization_id AND e.id=l.entry_id
             AND e.status='posted' AND e.currency_code=%s
             AND (%s::date IS NULL OR e.entry_date<=%s)
            WHERE a.organization_id=%s AND a.is_active=TRUE
            GROUP BY a.id ORDER BY a.code
            """, (currency_code,as_of,as_of,principal.organization_id)
        )).fetchall()
    debit_total = sum(row["debit_minor"] for row in rows)
    credit_total = sum(row["credit_minor"] for row in rows)
    return {"currency_code": currency_code, "as_of": as_of,
            "items": rows, "total_debit_minor": debit_total,
            "total_credit_minor": credit_total,
            "balanced": debit_total == credit_total}


@router.get("/reports/profit-and-loss")
async def profit_and_loss(
    date_from: date,
    date_to: date,
    currency_code: str = Query(pattern=r"^[A-Z]{3}$"),
    principal: Principal = Depends(require_permissions("accounting.read")),
    database: Database = Depends(get_database),
) -> dict:
    _validate_period(date_from,date_to)
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT a.id,a.code,a.name,a.account_type,
              COALESCE(SUM(l.debit_minor) FILTER (WHERE e.id IS NOT NULL),0)::bigint AS debit_minor,
              COALESCE(SUM(l.credit_minor) FILTER (WHERE e.id IS NOT NULL),0)::bigint AS credit_minor
            FROM accounts a
            LEFT JOIN journal_lines l
              ON l.organization_id=a.organization_id AND l.account_id=a.id
            LEFT JOIN journal_entries e
              ON e.organization_id=l.organization_id AND e.id=l.entry_id
             AND e.status='posted' AND e.currency_code=%s
             AND e.entry_date BETWEEN %s AND %s
            WHERE a.organization_id=%s AND a.is_active=TRUE
              AND a.account_type IN ('revenue','expense')
            GROUP BY a.id ORDER BY a.code
            """, (currency_code,date_from,date_to,principal.organization_id)
        )).fetchall()
    revenue = sum(row["credit_minor"]-row["debit_minor"]
                  for row in rows if row["account_type"]=="revenue")
    expenses = sum(row["debit_minor"]-row["credit_minor"]
                   for row in rows if row["account_type"]=="expense")
    return {"currency_code": currency_code, "date_from": date_from, "date_to": date_to,
            "items": rows, "revenue_minor": revenue, "expenses_minor": expenses,
            "net_profit_minor": revenue-expenses}
