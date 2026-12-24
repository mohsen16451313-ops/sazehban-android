#!/usr/bin/env bash
set -euo pipefail

python - <<'PY'
import importlib.util
import json
import os
import shutil
from pathlib import Path

checks = {}
image = Path(os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "/models/sdxl"))
video = Path(os.getenv("SAZEHBAN_VIDEO_MODEL_PATH", "/models/stable-video-diffusion"))
tts = Path(os.getenv("SAZEHBAN_TTS_MODEL_PATH", "/models/tts/fa_IR-amir-medium.onnx"))
story = Path(os.getenv("SAZEHBAN_STORY_MODEL_PATH", "/models/storyboard-instruct"))

checks["cuda"] = False
try:
    import torch
    checks["cuda"] = bool(torch.cuda.is_available())
    checks["gpu_name"] = torch.cuda.get_device_name(0) if checks["cuda"] else None
except Exception:
    checks["gpu_name"] = None

checks["ffmpeg"] = shutil.which("ffmpeg") is not None
checks["sdxl"] = (image / "model_index.json").is_file()
checks["stable_video_diffusion"] = (video / "model_index.json").is_file()
checks["piper_runtime"] = importlib.util.find_spec("piper") is not None
checks["persian_voice"] = tts.is_file() and Path(str(tts) + ".json").is_file()
checks["story_model"] = (
    story.is_dir() and (story / "config.json").is_file()
    and (any(story.glob("*.safetensors")) or any(story.glob("pytorch_model*.bin")))
    and any((story / name).is_file() for name in ("tokenizer.json", "tokenizer.model", "vocab.json"))
)

print(json.dumps(checks, ensure_ascii=False, indent=2))
required = ("cuda", "ffmpeg", "sdxl", "stable_video_diffusion",
            "piper_runtime", "persian_voice", "story_model")
missing = [name for name in required if not checks.get(name)]
if missing:
    raise SystemExit("Media stack is not ready: " + ", ".join(missing))
print("SAZEHBAN_MEDIA_STACK_READY")
PY
