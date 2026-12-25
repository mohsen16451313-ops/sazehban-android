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
