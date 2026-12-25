#!/usr/bin/env bash
set -euo pipefail

python - <<'PY'
import importlib.util
import json
import os
import shutil
from pathlib import Path

model = Path(os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "/models/sdxl"))
checks = {
    "ffmpeg": shutil.which("ffmpeg") is not None,
    "model_index": (model / "model_index.json").is_file(),
    "diffusers": importlib.util.find_spec("diffusers") is not None,
}
for component in ("unet", "vae", "text_encoder", "text_encoder_2"):
    folder = model / component
    checks[f"{component}_weights"] = (
        folder.is_dir()
        and any(p.is_file() and p.stat().st_size >= 1024 * 1024
                for p in folder.rglob("*.safetensors"))
    )
try:
    import torch
    checks["cuda"] = bool(torch.cuda.is_available())
    checks["gpu_name"] = torch.cuda.get_device_name(0) if checks["cuda"] else None
except Exception:
    checks["cuda"] = False
    checks["gpu_name"] = None

print(json.dumps(checks, ensure_ascii=False, indent=2))
required = ("model_index", "diffusers", "unet_weights", "vae_weights",
            "text_encoder_weights", "text_encoder_2_weights", "cuda")
missing = [key for key in required if not checks.get(key)]
if missing:
    raise SystemExit("Image stack is not structurally ready: " + ", ".join(missing))
print("SAZEHBAN_IMAGE_STACK_STRUCTURALLY_READY")
PY
