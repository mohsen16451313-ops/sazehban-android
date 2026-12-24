from datetime import date
from uuid import uuid4

import pytest
from fastapi import HTTPException
from pydantic import ValidationError

from app.api.accounting import (
    AccountCreate,
    JournalCreate,
    JournalLineInput,
    _validate_period,
)


def test_journal_requires_exact_double_entry_balance():
    account_debit, account_credit = uuid4(), uuid4()
    journal = JournalCreate(
        entry_date=date(2026, 12, 24),
        description="Initial contribution",
        currency_code="EUR",
        lines=[
            JournalLineInput(account_id=account_debit, debit_minor=12500),
            JournalLineInput(account_id=account_credit, credit_minor=12500),
        ],
    )
    assert sum(line.debit_minor for line in journal.lines) == 12500
    assert sum(line.credit_minor for line in journal.lines) == 12500

    with pytest.raises(ValidationError, match="balance exactly"):
        JournalCreate(
            entry_date=date(2026, 12, 24),
            description="Unbalanced",
            currency_code="EUR",
            lines=[
                JournalLineInput(account_id=account_debit, debit_minor=12500),
                JournalLineInput(account_id=account_credit, credit_minor=12499),
            ],
        )


def test_journal_line_must_be_debit_or_credit_not_both_or_neither():
    with pytest.raises(ValidationError):
        JournalLineInput(account_id=uuid4(), debit_minor=0, credit_minor=0)
    with pytest.raises(ValidationError):
        JournalLineInput(account_id=uuid4(), debit_minor=100, credit_minor=100)


def test_account_code_is_validated_and_normalized():
    account = AccountCreate(code=" 100-01 ", name="Cash", account_type="asset")
    assert account.code == "100-01"
    with pytest.raises(ValidationError):
        AccountCreate(code="bad code", name="Cash", account_type="asset")


def test_reporting_period_must_be_ordered():
    with pytest.raises(HTTPException) as error:
        _validate_period(date(2026, 12, 25), date(2026, 12, 24))
    assert error.value.status_code == 422
