import os

from app.api.engines import engine_status
from app.core.config import ProviderConfig, Settings


def make_settings(enabled: bool, tasks: tuple[str, ...] = ("text", "code")):
    return Settings(
        database_url=None, jwt_secret="x" * 40, bootstrap_token=None,
        jwt_issuer="test", jwt_audience="test-client", jwt_ttl_minutes=30,
        max_request_cost_minor=100, max_output_tokens=1024,
        worker_poll_seconds=1.0, worker_max_attempts=3,
        external_ai_enabled=enabled,
        providers=(ProviderConfig(
            provider_key="primary", base_url="https://api.example.com/v1",
            model="example-model", api_key_env="SAZEHBAN_TEST_PROVIDER_KEY",
            priority=10, tasks=tasks,
            input_cost_minor_per_1k=1, output_cost_minor_per_1k=2,
        ),),
    )


def test_engine_status_never_marks_external_provider_ready_when_policy_is_off(monkeypatch):
    monkeypatch.setenv("SAZEHBAN_TEST_PROVIDER_KEY", "not-a-real-secret")
    result = engine_status(make_settings(False))
    assert result["external_processing_enabled"] is False
    assert result["router_status"] == "not_ready"
    assert result["providers"][0]["status"] == "policy_disabled"
    assert "api_key" not in result["providers"][0]


def test_engine_status_reports_missing_credential_without_exposing_env_name(monkeypatch):
    monkeypatch.delenv("SAZEHBAN_TEST_PROVIDER_KEY", raising=False)
    result = engine_status(make_settings(True))
    assert result["providers"][0]["status"] == "credential_missing"
    assert "SAZEHBAN_TEST_PROVIDER_KEY" not in str(result)


def test_engine_status_reports_ready_only_when_policy_and_credential_are_enabled(monkeypatch):
    monkeypatch.setenv("SAZEHBAN_TEST_PROVIDER_KEY", "not-a-real-secret")
    result = engine_status(make_settings(True))
    assert result["router_status"] == "ready"
    assert result["providers"][0]["status"] == "ready"
    assert result["providers"][0]["credential_ready"] is True


def test_code_only_provider_does_not_unlock_text_chat(monkeypatch):
    monkeypatch.setenv("SAZEHBAN_TEST_PROVIDER_KEY", "not-a-real-secret")
    result = engine_status(make_settings(True, tasks=("code",)))
    assert result["providers"][0]["status"] == "ready"
    assert result["router_status"] == "not_ready"


def test_text_provider_unlocks_chat_even_when_other_tasks_are_unavailable(monkeypatch):
    monkeypatch.setenv("SAZEHBAN_TEST_PROVIDER_KEY", "not-a-real-secret")
    result = engine_status(make_settings(True, tasks=("text",)))
    assert result["router_status"] == "ready"


def test_local_provider_is_ready_without_external_processing_policy(monkeypatch):
    from app.core.config import ProviderConfig

    settings = Settings(
        database_url=None, jwt_secret="x" * 40, bootstrap_token=None,
        jwt_issuer="test", jwt_audience="test-client", jwt_ttl_minutes=30,
        max_request_cost_minor=100, max_output_tokens=1024,
        worker_poll_seconds=1.0, worker_max_attempts=3,
        external_ai_enabled=False,
        providers=(ProviderConfig(
            provider_key="qwen-local", base_url="https://qwen.internal/v1",
            model="Qwen/Qwen4-35B-A3B", api_key_env="", priority=10,
            tasks=("text", "code"), input_cost_minor_per_1k=0,
            output_cost_minor_per_1k=0, provider_type="self_hosted",
            auth_required=False,
        ),),
        local_ai_enabled=True,
    )
    result = engine_status(settings)
    assert result["external_processing_enabled"] is False
    assert result["local_processing_enabled"] is True
    assert result["router_status"] == "ready"
    assert result["providers"][0]["status"] == "ready"
    assert result["providers"][0]["credential_ready"] is True
