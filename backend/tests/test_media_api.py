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
