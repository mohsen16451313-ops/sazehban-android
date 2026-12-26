from app.media.audio import piper_model_configured


def test_piper_voice_requires_model_and_adjacent_config(monkeypatch, tmp_path):
    model = tmp_path / "voice.onnx"
    monkeypatch.setenv("SAZEHBAN_TTS_MODEL_PATH", str(model))
    assert piper_model_configured() is False
    model.write_bytes(b"model")
    assert piper_model_configured() is False
    (tmp_path / "voice.onnx.json").write_text("{}", encoding="utf-8")
    assert piper_model_configured() is True
