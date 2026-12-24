from fastapi.testclient import TestClient

from app.core.config import Settings
from app.main import create_app


def settings_without_database():
    return Settings(
        database_url=None, jwt_secret=None, bootstrap_token=None,
        jwt_issuer="sazehban-test", jwt_audience="sazehban-test-client",
        jwt_ttl_minutes=60, max_request_cost_minor=100,
        max_output_tokens=4096, worker_poll_seconds=1.0, external_ai_enabled=False,
        worker_max_attempts=3, providers=(),
    )


def test_liveness_is_available_without_database():
    client = TestClient(create_app(settings_without_database()))
    response = client.get("/health/live")
    assert response.status_code == 200
    assert response.json()["status"] == "alive"


def test_readiness_fails_closed_when_database_is_not_configured():
    client = TestClient(create_app(settings_without_database()))
    response = client.get("/health/ready")
    assert response.status_code == 503
    assert response.json()["status"] == "not_ready"


def test_initialization_endpoint_is_not_open_without_bootstrap_secret():
    client = TestClient(create_app(settings_without_database()))
    response = client.post("/api/v1/auth/bootstrap", json={
        "organization_name": "Example Org",
        "organization_slug": "example-org",
        "owner_email": "owner@example.invalid",
        "owner_display_name": "Owner",
        "owner_password": "a-very-long-test-password",
    })
    assert response.status_code == 503
