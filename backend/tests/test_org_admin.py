from uuid import uuid4

import pytest
from fastapi import HTTPException

from app.api.org_admin import (
    _assert_permission_subset,
    _invitation_organization,
    _new_invitation_token,
    _token_digest,
)


def test_invitation_token_binds_organization_and_is_not_reversible_to_secret():
    organization_id = uuid4()
    token = _new_invitation_token(organization_id)
    assert _invitation_organization(token) == organization_id
    assert len(_token_digest(token)) == 64
    assert token != _token_digest(token)


def test_invitation_token_rejects_malformed_input():
    with pytest.raises(HTTPException) as error:
        _invitation_organization("not-a-valid-invitation")
    assert error.value.status_code == 400


def test_role_grants_cannot_escalate_callers_permissions():
    _assert_permission_subset({"chat.use", "sales.read"}, frozenset({"chat.use", "sales.read"}))
    with pytest.raises(HTTPException) as error:
        _assert_permission_subset({"users.admin", "upgrades.approve"}, frozenset({"chat.use"}))
    assert error.value.status_code == 403
