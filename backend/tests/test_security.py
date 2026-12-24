from uuid import uuid4

import pytest

from app.core.config import Settings
from app.core.security import decode_access_token, hash_password, issue_access_token, verify_password


def test_password_hash_verifies_without_storing_plaintext():
    raw = "a-secure-long-test-password"
    encoded = hash_password(raw)
    assert raw not in encoded
    assert verify_password(encoded, raw)
    assert not verify_password(encoded, "incorrect-password")


def test_access_token_is_bound_to_subject_and_organization():
    settings = Settings(
        database_url=None, jwt_secret="x" * 48, bootstrap_token=None,
        jwt_issuer="sazehban-test", jwt_audience="android-test",
        jwt_ttl_minutes=30, max_request_cost_minor=100,
        max_output_tokens=1024, worker_poll_seconds=1.0,
        worker_max_attempts=3, providers=(),
    )
    user_id, org_id = uuid4(), uuid4()
    token = issue_access_token(settings, user_id=user_id, organization_id=org_id)
    assert decode_access_token(settings, token) == (user_id, org_id)


def test_short_password_is_rejected():
    with pytest.raises(ValueError):
        hash_password("too-short")
