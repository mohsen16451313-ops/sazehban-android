import asyncio

import pytest
from fastapi import HTTPException

from app.api.media import _asset_path


def test_media_asset_path_is_confined_to_configured_root(monkeypatch, tmp_path):
    monkeypatch.setenv("SAZEHBAN_MEDIA_ROOT", str(tmp_path / "media"))
    result = _asset_path("org-id/job-id.mp4")
    assert result == (tmp_path / "media" / "org-id" / "job-id.mp4").resolve()


def test_media_asset_path_rejects_parent_traversal(monkeypatch, tmp_path):
    monkeypatch.setenv("SAZEHBAN_MEDIA_ROOT", str(tmp_path / "media"))
    with pytest.raises(HTTPException) as error:
        _asset_path("../../etc/passwd")
    assert error.value.status_code == 500


def test_image_render_request_accepts_bounded_prompt_and_dimensions():
    from app.api.media import ImageRenderRequest
    body = ImageRenderRequest(prompt="A cinematic Persian garden", width=1024, height=768)
    assert body.prompt == "A cinematic Persian garden"
    assert body.width == 1024
    assert body.height == 768


def test_image_render_request_rejects_out_of_range_dimensions_and_seed():
    from pydantic import ValidationError
    from app.api.media import ImageRenderRequest
    with pytest.raises(ValidationError):
        ImageRenderRequest(prompt="test", width=256, height=1024)
    with pytest.raises(ValidationError):
        ImageRenderRequest(prompt="test", width=1024, height=2048)
    with pytest.raises(ValidationError):
        ImageRenderRequest(prompt="test", seed=-1)


def test_image_render_request_rejects_empty_or_oversized_prompt():
    from pydantic import ValidationError
    from app.api.media import ImageRenderRequest
    with pytest.raises(ValidationError):
        ImageRenderRequest(prompt=" ")
    with pytest.raises(ValidationError):
        ImageRenderRequest(prompt="x" * 4001)


def test_media_asset_path_accepts_confined_png(monkeypatch, tmp_path):
    monkeypatch.setenv("SAZEHBAN_MEDIA_ROOT", str(tmp_path / "media"))
    result = _asset_path("org-id/job-id.png")
    assert result == (tmp_path / "media" / "org-id" / "job-id.png").resolve()



def test_media_job_failure_is_ignored_after_worker_loses_lease():
    from types import SimpleNamespace
    from uuid import uuid4
    from app.worker import _fail_job

    class Cursor:
        rowcount = 0

    class Connection:
        def __init__(self):
            self.calls = 0

        async def execute(self, query, params=None):
            self.calls += 1
            return Cursor()

    class ConnectionContext:
        def __init__(self, connection):
            self.connection = connection

        async def __aenter__(self):
            return self.connection

        async def __aexit__(self, *args):
            return False

    class Database:
        def __init__(self):
            self.connection_instance = Connection()

        def connection(self, organization_id):
            return ConnectionContext(self.connection_instance)

    database = Database()
    job = {
        "organization_id": uuid4(),
        "id": uuid4(),
        "attempts": 1,
        "worker_id": "worker-old",
    }
    result = asyncio.run(_fail_job(
        database, job, "TEST_FAILURE",
        SimpleNamespace(worker_max_attempts=3), "MEDIA_IMAGE_FAILED",
    ))
    assert result is False
    assert database.connection_instance.calls == 1


def test_media_attempt_storage_keys_are_unique_and_tenant_scoped(monkeypatch, tmp_path):
    from pathlib import Path
    from uuid import uuid4
    from app.worker import _media_attempt_storage_paths

    organization_id = uuid4()
    job_id = uuid4()
    root = (tmp_path / "media").resolve()
    first = _media_attempt_storage_paths(root, organization_id, job_id, ".png")
    second = _media_attempt_storage_paths(root, organization_id, job_id, ".png")

    assert first[0] != second[0]
    assert first[0].startswith(f"{organization_id}/{job_id}/")
    assert first[1] != second[1]
    assert first[2] != second[2]
    assert first[1].parent == first[2].parent
    assert root in first[1].parents


def test_stale_chat_worker_cannot_mark_job_failed_or_write_audit():
    from types import SimpleNamespace
    from uuid import uuid4
    from app.worker import process_chat_job

    class Cursor:
        rowcount = 0

    class Connection:
        def __init__(self):
            self.calls = 0
        async def execute(self, query, params=None):
            self.calls += 1
            if "SELECT role_key,content" in query:
                return SimpleNamespace(fetchall=lambda: [])
            return Cursor()

    class Context:
        def __init__(self, connection): self.connection = connection
        async def __aenter__(self): return self.connection
        async def __aexit__(self, *args): return False

    class Database:
        def __init__(self): self.conn = Connection()
        def connection(self, organization_id=None): return Context(self.conn)

    database = Database()
    job = {
        "organization_id": uuid4(), "id": uuid4(), "attempts": 1,
        "worker_id": "old-worker", "payload": {
            "conversation_id": str(uuid4()), "content": "hello",
            "task_type": "text", "max_cost_minor": 100, "max_output_tokens": 128,
        },
    }
    settings = SimpleNamespace(
        providers=(), external_ai_enabled=False, local_ai_enabled=False,
        worker_max_attempts=3,
    )
    asyncio.run(process_chat_job(database, job, settings))
    # No provider is configured; conditional failure UPDATE returns rowcount=0.
    # The stale worker must not write an audit row after losing the lease.
    assert database.conn.calls == 1



def test_image_job_renderer_passes_staging_path_and_requested_dimensions(monkeypatch, tmp_path):
    from app import worker

    captured = {}
    def fake_generate(providers, external_enabled, prompt, output_path,
                      width, height, negative_prompt, seed):
        captured.update({
            "providers": providers, "external_enabled": external_enabled,
            "prompt": prompt, "output_path": output_path,
            "width": width, "height": height,
            "negative_prompt": negative_prompt, "seed": seed,
        })
        return output_path

    monkeypatch.setattr(worker, "configured_image_providers", lambda: ())
    monkeypatch.setattr(worker, "image_provider_ready", lambda providers: False)
    monkeypatch.setattr(worker, "generate_image", fake_generate)
    monkeypatch.setenv("SAZEHBAN_IMAGE_EXTERNAL_ENABLED", "true")
    staging = tmp_path / "attempt.partial.png"
    payload = {
        "prompt": "A realistic Persian hotel lobby",
        "width": 1536, "height": 1024,
        "negative_prompt": "blurry", "seed": 42,
    }

    result = worker._render_image_payload(payload, staging)

    assert result == staging
    assert captured == {
        "providers": (), "external_enabled": False,
        "prompt": "A realistic Persian hotel lobby", "output_path": staging,
        "width": 1536, "height": 1024,
        "negative_prompt": "blurry", "seed": 42,
    }
