from pathlib import Path

import yaml


def test_compose_deployment_uses_separate_runtime_role_and_ordered_migrations():
    root = Path(__file__).parents[1]
    compose = yaml.safe_load((root / "docker-compose.yml").read_text(encoding="utf-8"))
    services = compose["services"]

    assert {"db", "db-roles", "migrate", "api", "worker"}.issubset(services)
    assert services["db-roles"]["depends_on"]["db"]["condition"] == "service_healthy"
    assert services["migrate"]["depends_on"]["db-roles"]["condition"] == "service_completed_successfully"
    assert services["api"]["depends_on"]["migrate"]["condition"] == "service_completed_successfully"
    assert services["worker"]["depends_on"]["migrate"]["condition"] == "service_completed_successfully"
    assert "127.0.0.1:8000:8000" in services["api"]["ports"]
    assert "127.0.0.1:5432:5432" in services["db"]["ports"]

    role_sql = (root / "deploy" / "create_app_role.sql").read_text(encoding="utf-8")
    assert "NOBYPASSRLS" in role_sql
    assert "NOSUPERUSER" in role_sql

    dockerfile = (root / "Dockerfile").read_text(encoding="utf-8")
    assert "USER 10001:10001" in dockerfile
