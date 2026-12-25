from app.media.local_diffusion import local_video_models_ready


def test_local_video_engine_is_not_ready_without_explicit_model_paths(monkeypatch, tmp_path):
    monkeypatch.delenv("SAZEHBAN_IMAGE_MODEL_PATH", raising=False)
    monkeypatch.delenv("SAZEHBAN_VIDEO_MODEL_PATH", raising=False)
    assert local_video_models_ready() is False


def test_local_video_engine_is_not_ready_for_missing_model_directories(monkeypatch, tmp_path):
    monkeypatch.setenv("SAZEHBAN_IMAGE_MODEL_PATH", str(tmp_path / "missing-image"))
    monkeypatch.setenv("SAZEHBAN_VIDEO_MODEL_PATH", str(tmp_path / "missing-video"))
    assert local_video_models_ready() is False


def test_local_video_engine_rejects_directories_without_diffusers_model_indexes(monkeypatch, tmp_path):
    image_dir = tmp_path / "image"
    video_dir = tmp_path / "video"
    image_dir.mkdir()
    video_dir.mkdir()
    monkeypatch.setenv("SAZEHBAN_IMAGE_MODEL_PATH", str(image_dir))
    monkeypatch.setenv("SAZEHBAN_VIDEO_MODEL_PATH", str(video_dir))
    assert local_video_models_ready() is False


def test_local_image_engine_is_not_ready_without_explicit_model_path(monkeypatch):
    monkeypatch.delenv("SAZEHBAN_IMAGE_MODEL_PATH", raising=False)
    from app.media.local_diffusion import local_image_models_ready
    assert local_image_models_ready() is False


def test_local_image_engine_is_not_ready_for_missing_model_index(monkeypatch, tmp_path):
    from app.media.local_diffusion import local_image_models_ready
    monkeypatch.setenv("SAZEHBAN_IMAGE_MODEL_PATH", str(tmp_path / "missing"))
    assert local_image_models_ready() is False


def test_local_image_engine_rejects_model_index_without_real_component_weights(monkeypatch, tmp_path):
    from app.media.local_diffusion import local_image_models_ready

    model = tmp_path / "sdxl"
    model.mkdir()
    (model / "model_index.json").write_text("{}", encoding="utf-8")
    for component in ("unet", "vae", "text_encoder", "text_encoder_2"):
        (model / component).mkdir()
    monkeypatch.setenv("SAZEHBAN_IMAGE_MODEL_PATH", str(model))
    assert local_image_models_ready() is False
