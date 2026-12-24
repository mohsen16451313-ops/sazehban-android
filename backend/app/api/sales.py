from __future__ import annotations

import re
from collections import defaultdict
from datetime import date
from decimal import Decimal, ROUND_HALF_UP
from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, Field, field_validator

from app.api.dependencies import get_database, require_permissions
from app.core.database import Database
from app.core.security import Principal

router = APIRouter(prefix="/api/v1/sales", tags=["sales"])
_SKU = re.compile(r"^[A-Za-z0-9._/-]{1,48}$")
_MAX_MINOR = 9_223_372_036_854_775_807


class CustomerCreate(BaseModel):
    name: str = Field(min_length=2, max_length=160)
    phone: str | None = Field(default=None, max_length=40)
    tax_identifier: str | None = Field(default=None, max_length=64)


class ProductCreate(BaseModel):
    sku: str = Field(min_length=1, max_length=48)
    name: str = Field(min_length=2, max_length=160)
    unit: str = Field(min_length=1, max_length=24)
    sale_price_minor: int = Field(ge=0, le=_MAX_MINOR)
    currency_code: str = Field(pattern=r"^[A-Z]{3}$")

    @field_validator("sku")
    @classmethod
    def validate_sku(cls, value: str) -> str:
        value = value.strip()
        if not _SKU.fullmatch(value):
            raise ValueError("Invalid SKU")
        return value


class WarehouseCreate(BaseModel):
    name: str = Field(min_length=2, max_length=120)


class StockReceipt(BaseModel):
    product_id: UUID
    warehouse_id: UUID
    quantity: Decimal = Field(gt=0, max_digits=18, decimal_places=3)


class InvoiceLineCreate(BaseModel):
    product_id: UUID
    warehouse_id: UUID
    quantity: Decimal = Field(gt=0, max_digits=18, decimal_places=3)
    discount_minor: int = Field(default=0, ge=0, le=_MAX_MINOR)


class InvoiceCreate(BaseModel):
    customer_id: UUID | None = None
    issue_date: date
    currency_code: str = Field(pattern=r"^[A-Z]{3}$")
    tax_minor: int = Field(default=0, ge=0, le=_MAX_MINOR)
    lines: list[InvoiceLineCreate] = Field(min_length=1, max_length=100)


async def _lock_stock_pair(connection, organization_id: UUID, product_id: UUID, warehouse_id: UUID):
    key = f"{product_id}:{warehouse_id}"
    await connection.execute(
        "SELECT pg_advisory_xact_lock(hashtext(%s),hashtext(%s))",
        (str(organization_id),key)
    )


async def _stock_on_hand(connection, organization_id: UUID, product_id: UUID, warehouse_id: UUID) -> Decimal:
    row = await (await connection.execute(
        """
        SELECT COALESCE(SUM(
            CASE
              WHEN movement_type IN ('receipt','return','transfer_in') THEN quantity
              WHEN movement_type IN ('issue','transfer_out') THEN -quantity
              ELSE 0
            END
        ),0) AS on_hand
        FROM stock_movements
        WHERE organization_id=%s AND product_id=%s AND warehouse_id=%s
        """, (organization_id,product_id,warehouse_id)
    )).fetchone()
    return Decimal(row["on_hand"])


@router.get("/customers")
async def list_customers(
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,name,phone,tax_identifier,created_at
            FROM customers WHERE organization_id=%s ORDER BY name LIMIT 500
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/customers", status_code=status.HTTP_201_CREATED)
async def create_customer(
    body: CustomerCreate,
    principal: Principal = Depends(require_permissions("sales.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """
            INSERT INTO customers(organization_id,name,phone,tax_identifier)
            VALUES (%s,%s,%s,%s)
            RETURNING id,name,phone,tax_identifier,created_at
            """, (principal.organization_id,body.name.strip(),body.phone,body.tax_identifier)
        )).fetchone()
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result)
            VALUES (%s,%s,'user','CUSTOMER_CREATED','customer',%s,'success')
            """, (principal.organization_id,principal.user_id,row["id"])
        )
    return row


@router.get("/products")
async def list_products(
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,sku,name,unit,sale_price_minor,currency_code,is_active
            FROM products WHERE organization_id=%s ORDER BY name LIMIT 1000
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/products", status_code=status.HTTP_201_CREATED)
async def create_product(
    body: ProductCreate,
    principal: Principal = Depends(require_permissions("sales.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        try:
            row = await (await connection.execute(
                """
                INSERT INTO products(
                    organization_id,sku,name,unit,sale_price_minor,currency_code
                ) VALUES (%s,%s,%s,%s,%s,%s)
                RETURNING id,sku,name,unit,sale_price_minor,currency_code,is_active
                """, (principal.organization_id,body.sku,body.name.strip(),body.unit.strip(),
                      body.sale_price_minor,body.currency_code)
            )).fetchone()
        except Exception as exc:
            if getattr(exc,"sqlstate",None) == "23505":
                raise HTTPException(status_code=409, detail="Product SKU already exists")
            raise
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','PRODUCT_CREATED','product',%s,'success',
                    jsonb_build_object('sku',%s,'currency_code',%s))
            """, (principal.organization_id,principal.user_id,row["id"],body.sku,body.currency_code)
        )
    return row


@router.get("/warehouses")
async def list_warehouses(
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            "SELECT id,name,is_active FROM warehouses WHERE organization_id=%s ORDER BY name",
            (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/warehouses", status_code=status.HTTP_201_CREATED)
async def create_warehouse(
    body: WarehouseCreate,
    principal: Principal = Depends(require_permissions("sales.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        row = await (await connection.execute(
            """
            INSERT INTO warehouses(organization_id,name)
            VALUES (%s,%s) RETURNING id,name,is_active
            """, (principal.organization_id,body.name.strip())
        )).fetchone()
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result)
            VALUES (%s,%s,'user','WAREHOUSE_CREATED','warehouse',%s,'success')
            """, (principal.organization_id,principal.user_id,row["id"])
        )
    return row


@router.post("/stock/receipts", status_code=status.HTTP_201_CREATED)
async def receive_stock(
    body: StockReceipt,
    principal: Principal = Depends(require_permissions("sales.write")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        product = await (await connection.execute(
            "SELECT id FROM products WHERE organization_id=%s AND id=%s AND is_active=TRUE",
            (principal.organization_id,body.product_id)
        )).fetchone()
        warehouse = await (await connection.execute(
            "SELECT id FROM warehouses WHERE organization_id=%s AND id=%s AND is_active=TRUE",
            (principal.organization_id,body.warehouse_id)
        )).fetchone()
        if product is None or warehouse is None:
            raise HTTPException(status_code=422, detail="Active product and warehouse are required")
        await _lock_stock_pair(connection,principal.organization_id,body.product_id,body.warehouse_id)
        movement = await (await connection.execute(
            """
            INSERT INTO stock_movements(
                organization_id,product_id,warehouse_id,movement_type,quantity,
                source_type,created_by
            ) VALUES (%s,%s,%s,'receipt',%s,'manual_receipt',%s)
            RETURNING id,product_id,warehouse_id,movement_type,quantity,occurred_at
            """, (principal.organization_id,body.product_id,body.warehouse_id,
                  body.quantity,principal.user_id)
        )).fetchone()
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','STOCK_RECEIVED','stock_movement',%s,'success',
                    jsonb_build_object('quantity',%s))
            """, (principal.organization_id,principal.user_id,movement["id"],str(body.quantity))
        )
    return movement


@router.get("/stock")
async def list_stock(
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT p.id AS product_id,p.sku,p.name AS product_name,p.unit,
                   w.id AS warehouse_id,w.name AS warehouse_name,
                   SUM(CASE
                     WHEN sm.movement_type IN ('receipt','return','transfer_in') THEN sm.quantity
                     WHEN sm.movement_type IN ('issue','transfer_out') THEN -sm.quantity
                     ELSE 0 END) AS quantity_on_hand
            FROM stock_movements sm
            JOIN products p ON p.organization_id=sm.organization_id AND p.id=sm.product_id
            JOIN warehouses w ON w.organization_id=sm.organization_id AND w.id=sm.warehouse_id
            WHERE sm.organization_id=%s
            GROUP BY p.id,w.id ORDER BY p.name,w.name
            """, (principal.organization_id,)
        )).fetchall()
    return {"items": rows}


@router.post("/invoices", status_code=status.HTTP_201_CREATED)
async def create_invoice(
    body: InvoiceCreate,
    principal: Principal = Depends(require_permissions("sales.write")),
    database: Database = Depends(get_database),
) -> dict:
    product_ids = list({line.product_id for line in body.lines})
    warehouse_ids = list({line.warehouse_id for line in body.lines})
    async with database.connection(principal.organization_id) as connection:
        if body.customer_id is not None:
            customer = await (await connection.execute(
                "SELECT id FROM customers WHERE organization_id=%s AND id=%s",
                (principal.organization_id,body.customer_id)
            )).fetchone()
            if customer is None:
                raise HTTPException(status_code=422, detail="Customer does not belong to this organization")
        products = await (await connection.execute(
            """
            SELECT id,sale_price_minor,currency_code
            FROM products WHERE organization_id=%s AND id=ANY(%s) AND is_active=TRUE
            """, (principal.organization_id,product_ids)
        )).fetchall()
        product_map = {row["id"]: row for row in products}
        if set(product_map) != set(product_ids):
            raise HTTPException(status_code=422, detail="Invoice references an inactive or unknown product")
        if any(row["currency_code"] != body.currency_code for row in products):
            raise HTTPException(status_code=422, detail="Invoice currency must match every product price currency")
        warehouses = await (await connection.execute(
            """
            SELECT id FROM warehouses
            WHERE organization_id=%s AND id=ANY(%s) AND is_active=TRUE
            """, (principal.organization_id,warehouse_ids)
        )).fetchall()
        if {row["id"] for row in warehouses} != set(warehouse_ids):
            raise HTTPException(status_code=422, detail="Invoice references an inactive or unknown warehouse")

        subtotal = 0
        calculated_lines = []
        for line in body.lines:
            price = product_map[line.product_id]["sale_price_minor"]
            gross = int((Decimal(price)*line.quantity).quantize(Decimal("1"),rounding=ROUND_HALF_UP))
            if line.discount_minor > gross:
                raise HTTPException(status_code=422, detail="Line discount cannot exceed its gross amount")
            line_total = gross-line.discount_minor
            subtotal += line_total
            if subtotal > _MAX_MINOR:
                raise HTTPException(status_code=422, detail="Invoice subtotal exceeds supported monetary range")
            calculated_lines.append((line,price,line_total))
        total = subtotal+body.tax_minor
        if total > _MAX_MINOR:
            raise HTTPException(status_code=422, detail="Invoice total exceeds supported monetary range")

        await connection.execute(
            "SELECT pg_advisory_xact_lock(hashtext(%s),hashtext(%s))",
            (str(principal.organization_id),"sales-invoice-number")
        )
        number = await (await connection.execute(
            "SELECT COALESCE(MAX(invoice_number),0)+1 AS next_number FROM sales_invoices WHERE organization_id=%s",
            (principal.organization_id,)
        )).fetchone()
        invoice = await (await connection.execute(
            """
            INSERT INTO sales_invoices(
                organization_id,invoice_number,customer_id,issue_date,status,
                subtotal_minor,tax_minor,total_minor,currency_code,created_by
            ) VALUES (%s,%s,%s,%s,'draft',%s,%s,%s,%s,%s)
            RETURNING id,invoice_number,customer_id,issue_date,status,
                      subtotal_minor,tax_minor,total_minor,currency_code,created_by
            """, (principal.organization_id,number["next_number"],body.customer_id,
                  body.issue_date,subtotal,body.tax_minor,total,body.currency_code,principal.user_id)
        )).fetchone()
        for line,price,line_total in calculated_lines:
            await connection.execute(
                """
                INSERT INTO sales_invoice_lines(
                    organization_id,invoice_id,product_id,warehouse_id,quantity,
                    unit_price_minor,discount_minor,line_total_minor
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
                """, (principal.organization_id,invoice["id"],line.product_id,
                      line.warehouse_id,line.quantity,price,line.discount_minor,line_total)
            )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','SALES_INVOICE_DRAFT_CREATED','sales_invoice',%s,
                    'success',jsonb_build_object('invoice_number',%s,'line_count',%s))
            """, (principal.organization_id,principal.user_id,invoice["id"],
                  invoice["invoice_number"],len(body.lines))
        )
    return invoice


@router.post("/invoices/{invoice_id}/issue")
async def issue_invoice(
    invoice_id: UUID,
    principal: Principal = Depends(require_permissions("sales.issue")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        invoice = await (await connection.execute(
            """
            SELECT id,invoice_number,status,created_by
            FROM sales_invoices WHERE organization_id=%s AND id=%s FOR UPDATE
            """, (principal.organization_id,invoice_id)
        )).fetchone()
        if invoice is None:
            raise HTTPException(status_code=404, detail="Invoice not found")
        if invoice["status"] != "draft":
            raise HTTPException(status_code=409, detail="Only draft invoices can be issued")
        if invoice["created_by"] == principal.user_id:
            raise HTTPException(status_code=403, detail="Independent approval is required; creator cannot issue their own invoice")
        lines = await (await connection.execute(
            """
            SELECT product_id,warehouse_id,quantity
            FROM sales_invoice_lines
            WHERE organization_id=%s AND invoice_id=%s
            ORDER BY product_id,warehouse_id
            """, (principal.organization_id,invoice_id)
        )).fetchall()
        if not lines or any(line["warehouse_id"] is None for line in lines):
            raise HTTPException(status_code=409, detail="Invoice has no valid stock allocation")

        requested = defaultdict(Decimal)
        for line in lines:
            requested[(line["product_id"],line["warehouse_id"])] += Decimal(line["quantity"])
        for product_id,warehouse_id in sorted(requested,key=lambda pair:(str(pair[0]),str(pair[1]))):
            await _lock_stock_pair(connection,principal.organization_id,product_id,warehouse_id)
            available = await _stock_on_hand(connection,principal.organization_id,product_id,warehouse_id)
            if available < requested[(product_id,warehouse_id)]:
                raise HTTPException(status_code=409, detail="Insufficient stock for invoice issuance")

        for (product_id,warehouse_id),quantity in requested.items():
            await connection.execute(
                """
                INSERT INTO stock_movements(
                    organization_id,product_id,warehouse_id,movement_type,quantity,
                    source_type,source_id,created_by
                ) VALUES (%s,%s,%s,'issue',%s,'sales_invoice',%s,%s)
                """, (principal.organization_id,product_id,warehouse_id,quantity,
                      invoice_id,principal.user_id)
            )
        await connection.execute(
            """
            UPDATE sales_invoices SET status='issued',approved_by=%s,issued_at=now()
            WHERE organization_id=%s AND id=%s
            """, (principal.user_id,principal.organization_id,invoice_id)
        )
        await connection.execute(
            """
            INSERT INTO audit_logs(organization_id,actor_user_id,actor_type,action,
                resource_type,resource_id,result,metadata)
            VALUES (%s,%s,'user','SALES_INVOICE_ISSUED','sales_invoice',%s,
                    'success',jsonb_build_object('invoice_number',%s,'stock_lines',%s))
            """, (principal.organization_id,principal.user_id,invoice_id,
                  invoice["invoice_number"],len(requested))
        )
    return {"id":str(invoice_id),"status":"issued","approved_by":str(principal.user_id)}


@router.get("/invoices")
async def list_invoices(
    limit: int = Query(default=50,ge=1,le=200),
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT id,invoice_number,customer_id,issue_date,status,subtotal_minor,
                   tax_minor,total_minor,currency_code,created_by,approved_by,issued_at
            FROM sales_invoices WHERE organization_id=%s
            ORDER BY issue_date DESC,invoice_number DESC LIMIT %s
            """, (principal.organization_id,limit)
        )).fetchall()
    return {"items": rows}


@router.get("/invoices/{invoice_id}")
async def get_invoice(
    invoice_id: UUID,
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    async with database.connection(principal.organization_id) as connection:
        invoice = await (await connection.execute(
            """
            SELECT id,invoice_number,customer_id,issue_date,status,subtotal_minor,
                   tax_minor,total_minor,currency_code,created_by,approved_by,issued_at
            FROM sales_invoices WHERE organization_id=%s AND id=%s
            """, (principal.organization_id,invoice_id)
        )).fetchone()
        if invoice is None:
            raise HTTPException(status_code=404, detail="Invoice not found")
        lines = await (await connection.execute(
            """
            SELECT l.product_id,p.sku,p.name,p.unit,l.warehouse_id,w.name AS warehouse_name,
                   l.quantity,l.unit_price_minor,l.discount_minor,l.line_total_minor
            FROM sales_invoice_lines l
            JOIN products p ON p.organization_id=l.organization_id AND p.id=l.product_id
            LEFT JOIN warehouses w ON w.organization_id=l.organization_id AND w.id=l.warehouse_id
            WHERE l.organization_id=%s AND l.invoice_id=%s
            ORDER BY l.id
            """, (principal.organization_id,invoice_id)
        )).fetchall()
    return {"invoice":invoice,"lines":lines}


@router.get("/reports/sales")
async def sales_report(
    date_from: date,
    date_to: date,
    period: Literal["day","month"] = "day",
    principal: Principal = Depends(require_permissions("sales.read")),
    database: Database = Depends(get_database),
) -> dict:
    if date_from > date_to:
        raise HTTPException(status_code=422, detail="date_from must not be after date_to")
    async with database.connection(principal.organization_id) as connection:
        rows = await (await connection.execute(
            """
            SELECT date_trunc(%s,issue_date::timestamp)::date AS period_start,
                   currency_code,COUNT(*) AS invoice_count,
                   SUM(total_minor)::bigint AS total_minor
            FROM sales_invoices
            WHERE organization_id=%s AND status IN ('issued','paid')
              AND issue_date BETWEEN %s AND %s
            GROUP BY 1,2 ORDER BY 1,2
            """, (period,principal.organization_id,date_from,date_to)
        )).fetchall()
    return {"date_from":date_from,"date_to":date_to,"period":period,"items":rows}
