from __future__ import annotations

import json
import os
import re
import wave
from functools import lru_cache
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


@lru_cache(maxsize=8)
def _load_piper_voice(model_path: str):
    from piper import PiperVoice
    return PiperVoice.load(model_path)


def _voice_map() -> dict[str, str]:
    raw = os.getenv("SAZEHBAN_TTS_VOICE_MAP", "").strip()
    if not raw:
        return {}
    try:
        values = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise LocalAudioUnavailable("SAZEHBAN_TTS_VOICE_MAP must be valid JSON") from exc
    if not isinstance(values, dict):
        raise LocalAudioUnavailable("SAZEHBAN_TTS_VOICE_MAP must be a JSON object")
    return {str(name).strip().casefold(): str(path).strip()
            for name, path in values.items() if str(name).strip() and str(path).strip()}


def synthesize_persian_narration(text: str, output_path: Path) -> None:
    default_model = piper_model_path()
    if default_model is None:
        raise LocalAudioUnavailable("Persian Piper model and adjacent .onnx.json config are not installed")
    voices = _voice_map()
    segments: list[tuple[str, Path]] = []
    for line in text.splitlines():
        line = line.strip()
        if not line:
            continue
        match = re.match(r"^([^:：]{1,48})[:：]\s*(.+)$", line)
        if match and match.group(1).strip().casefold() in voices:
            model = Path(voices[match.group(1).strip().casefold()]).resolve()
            if not model.is_file() or not Path(str(model) + ".json").is_file():
                raise LocalAudioUnavailable("A mapped local character voice model is missing")
            segments.append((match.group(2).strip(), model))
        else:
            segments.append((line, default_model))
    if not segments:
        raise LocalAudioUnavailable("Narration text is empty")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    combined_frames = bytearray()
    audio_params = None
    for index, (segment, model_path) in enumerate(segments):
        temporary = output_path.with_name(f"{output_path.stem}-segment-{index:03d}.wav")
        try:
            voice = _load_piper_voice(str(model_path))
            with wave.open(str(temporary), "wb") as wav_file:
                voice.synthesize_wav(segment[:2000], wav_file)
            with wave.open(str(temporary), "rb") as wav_file:
                params = wav_file.getparams()
                frames = wav_file.readframes(wav_file.getnframes())
            signature = (params.nchannels, params.sampwidth, params.framerate, params.comptype)
            if audio_params is None:
                audio_params = signature
            elif signature != audio_params:
                raise LocalAudioUnavailable("Character voice models must use matching audio formats")
            combined_frames.extend(frames)
            silence_frames = int(params.framerate * 0.25)
            combined_frames.extend(b"\x00" * silence_frames * params.nchannels * params.sampwidth)
        except LocalAudioUnavailable:
            raise
        except Exception as exc:
            raise LocalAudioUnavailable("Local Persian narration synthesis failed") from exc
        finally:
            temporary.unlink(missing_ok=True)

    if audio_params is None:
        raise LocalAudioUnavailable("Local Persian narration produced no audio")
    channels, sample_width, sample_rate, compression = audio_params
    with wave.open(str(output_path), "wb") as wav_file:
        wav_file.setnchannels(channels)
        wav_file.setsampwidth(sample_width)
        wav_file.setframerate(sample_rate)
        wav_file.setcomptype(compression, "not compressed")
        wav_file.writeframes(bytes(combined_frames))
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
