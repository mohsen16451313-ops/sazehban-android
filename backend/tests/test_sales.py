from decimal import Decimal
from uuid import uuid4

import pytest
from pydantic import ValidationError

from app.api.sales import (
    CustomerCreate,
    InvoiceCreate,
    InvoiceLineCreate,
    ProductCreate,
    StockReceipt,
    WarehouseCreate,
)


def test_invoice_requires_positive_quantities_and_bounded_decimal_precision():
    valid = InvoiceCreate(
        issue_date="2026-12-24",
        currency_code="EUR",
        tax_minor=190,
        lines=[InvoiceLineCreate(
            product_id=uuid4(),warehouse_id=uuid4(),
            quantity=Decimal("2.125"),discount_minor=50
        )],
    )
    assert valid.lines[0].quantity == Decimal("2.125")
    with pytest.raises(ValidationError):
        InvoiceLineCreate(product_id=uuid4(),warehouse_id=uuid4(),quantity=Decimal("0"))
    with pytest.raises(ValidationError):
        InvoiceLineCreate(product_id=uuid4(),warehouse_id=uuid4(),quantity=Decimal("1.2345"))


def test_product_sku_and_currency_are_validated():
    product = ProductCreate(
        sku="TILE-60/60",name="Ceramic tile",unit="m2",
        sale_price_minor=12500,currency_code="EUR"
    )
    assert product.sku == "TILE-60/60"
    with pytest.raises(ValidationError):
        ProductCreate(
            sku="bad sku",name="Ceramic tile",unit="m2",
            sale_price_minor=12500,currency_code="EUR"
        )
    with pytest.raises(ValidationError):
        ProductCreate(
            sku="SKU-1",name="Ceramic tile",unit="m2",
            sale_price_minor=12500,currency_code="eur"
        )


def test_customer_warehouse_and_stock_receipt_models_validate():
    assert CustomerCreate(name="Customer One").name == "Customer One"
    assert WarehouseCreate(name="Main warehouse").name == "Main warehouse"
    receipt = StockReceipt(
        product_id=uuid4(),warehouse_id=uuid4(),quantity=Decimal("4.500")
    )
    assert receipt.quantity == Decimal("4.500")
    with pytest.raises(ValidationError):
        StockReceipt(product_id=uuid4(),warehouse_id=uuid4(),quantity=Decimal("-1"))
