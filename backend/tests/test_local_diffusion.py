from app.media.local_diffusion import local_video_models_ready


def test_local_video_engine_is_not_ready_without_explicit_model_paths(monkeypatch, tmp_path):
    monkeypatch.delenv("SAZEHBAN_IMAGE_MODEL_PATH", raising=False)
    monkeypatch.delenv("SAZEHBAN_VIDEO_MODEL_PATH", raising=False)
    assert local_video_models_ready() is False


def test_local_video_engine_is_not_ready_for_missing_model_directories(monkeypatch, tmp_path):
    monkeypatch.setenv("SAZEHBAN_IMAGE_MODEL_PATH", str(tmp_path / "missing-image"))
    monkeypatch.setenv("SAZEHBAN_VIDEO_MODEL_PATH", str(tmp_path / "missing-video"))
    assert local_video_models_ready() is False
