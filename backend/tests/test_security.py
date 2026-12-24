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
        max_output_tokens=1024, worker_poll_seconds=1.0, external_ai_enabled=False,
        worker_max_attempts=3, providers=(),
    )
    user_id, org_id = uuid4(), uuid4()
    token = issue_access_token(settings, user_id=user_id, organization_id=org_id)
    assert decode_access_token(settings, token) == (user_id, org_id)


def test_short_password_is_rejected():
    with pytest.raises(ValueError):
        hash_password("too-short")


def test_provider_configuration_rejects_plain_http_and_embedded_credentials():
    from app.core.config import _provider_configs

    insecure = '[{"provider_key":"x","base_url":"http://api.example.com/v1","model":"m","api_key_env":"X_KEY"}]'
    with pytest.raises(ValueError, match="HTTPS"):
        _provider_configs(insecure)

    embedded = '[{"provider_key":"x","base_url":"https://user:pass@example.com/v1","model":"m","api_key_env":"X_KEY"}]'
    with pytest.raises(ValueError, match="embedded"):
        _provider_configs(embedded)


def test_provider_configuration_accepts_https_and_restricts_task_types():
    from app.core.config import _provider_configs

    configured = _provider_configs(
        '[{"provider_key":"primary","base_url":"https://api.example.com/v1",'
        '"model":"m","api_key_env":"PRIMARY_KEY","tasks":["text","code"],'
        '"input_cost_minor_per_1k":1,"output_cost_minor_per_1k":2}]'
    )
    assert len(configured) == 1
    assert configured[0].tasks == ("text", "code")

    unsupported = '[{"provider_key":"media","base_url":"https://api.example.com/v1",'
    unsupported += '"model":"m","api_key_env":"MEDIA_KEY","tasks":["video"]}]'
    with pytest.raises(ValueError, match="text and code"):
        _provider_configs(unsupported)
