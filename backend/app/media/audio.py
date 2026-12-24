from __future__ import annotations

import os
import wave
from pathlib import Path



class LocalAudioUnavailable(RuntimeError):
    """Raised when an explicitly requested local voice model is unavailable."""


def piper_model_path() -> Path | None:
    value = os.getenv("SAZEHBAN_TTS_MODEL_PATH", "").strip()
    if not value:
        return None
    path = Path(value).resolve()
    return path if path.is_file() and Path(str(path) + ".json").is_file() else None


def piper_model_configured() -> bool:
    return piper_model_path() is not None


def piper_voice_ready() -> bool:
    if piper_model_path() is None:
        return False
    try:
        import importlib.util
        return importlib.util.find_spec("piper") is not None
    except (ImportError, ValueError):
        return False


def synthesize_persian_narration(text: str, output_path: Path) -> None:
    model = piper_model_path()
    if model is None:
        raise LocalAudioUnavailable("Persian Piper model and adjacent .onnx.json config are not installed")
    try:
        from piper import PiperVoice
        voice = PiperVoice.load(str(model))
        with wave.open(str(output_path), "wb") as wav_file:
            voice.synthesize_wav(text[:5000], wav_file)
    except Exception as exc:
        raise LocalAudioUnavailable("Local Persian narration synthesis failed") from exc
    if not output_path.is_file() or output_path.stat().st_size < 128:
        raise LocalAudioUnavailable("Local Persian narration produced no audio")


def generate_original_ambient_score(output_path: Path, duration_seconds: int,
                                    sample_rate: int = 22050) -> None:
    """Create an original, deterministic ambient pad locally; no music API or sample is used."""
    import numpy as np

    duration = max(6, min(30, int(duration_seconds)))
    count = duration * sample_rate
    time = np.arange(count, dtype=np.float32) / sample_rate
    # Slow four-chord progression using open fifths and gentle upper harmonics.
    chords = (
        (110.00, 164.81, 220.00, 261.63),
        (98.00, 146.83, 196.00, 246.94),
        (130.81, 196.00, 261.63, 329.63),
        (87.31, 130.81, 174.61, 220.00),
    )
    section = np.minimum((time / max(1.0, duration / 4)).astype(np.int32), 3)
    left = np.zeros(count, dtype=np.float32)
    right = np.zeros(count, dtype=np.float32)
    for index, chord in enumerate(chords):
        mask = section == index
        local_t = time[mask] - index * (duration / 4)
        if local_t.size == 0:
            continue
        envelope = np.minimum(1.0, local_t / 0.45) * np.minimum(
            1.0, (duration / 4 - local_t) / 0.45
        )
        envelope = np.clip(envelope, 0.0, 1.0)
        for note_index, frequency in enumerate(chord):
            modulation = 1.0 + 0.002 * np.sin(2 * np.pi * 0.07 * local_t + note_index)
            phase_l = 2 * np.pi * frequency * modulation * local_t
            phase_r = 2 * np.pi * frequency * (modulation + 0.0007) * local_t
            gain = (0.075 / (note_index + 1)) * envelope
            left[mask] += gain * (np.sin(phase_l) + 0.18 * np.sin(2 * phase_l))
            right[mask] += gain * (np.sin(phase_r) + 0.18 * np.sin(2 * phase_r))
    fade = np.minimum(1.0, time / 2.0) * np.minimum(1.0, (duration - time) / 2.0)
    stereo = np.stack((left * fade, right * fade), axis=1)
    stereo = np.clip(stereo, -0.8, 0.8)
    pcm = (stereo * 32767).astype("<i2")
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(output_path), "wb") as wav_file:
        wav_file.setnchannels(2)
        wav_file.setsampwidth(2)
        wav_file.setframerate(sample_rate)
        wav_file.writeframes(pcm.tobytes())
