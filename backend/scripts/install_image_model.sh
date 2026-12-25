#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="${SAZEHBAN_IMAGE_MODEL_PATH:-$ROOT/models/sdxl}"
mkdir -p "$DEST"

if ! command -v hf >/dev/null 2>&1; then
  python -m pip install --user --upgrade "huggingface_hub[cli]"
fi
HF_BIN="$(command -v hf || true)"
if [[ -z "$HF_BIN" && -x "$HOME/.local/bin/hf" ]]; then HF_BIN="$HOME/.local/bin/hf"; fi
if [[ -z "$HF_BIN" ]]; then
  echo "Hugging Face CLI is not on PATH" >&2
  exit 1
fi

"$HF_BIN" download stabilityai/stable-diffusion-xl-base-1.0 --local-dir "$DEST"
test -s "$DEST/model_index.json"
for component in unet vae text_encoder text_encoder_2; do
  test -d "$DEST/$component"
  find "$DEST/$component" -type f -name '*.safetensors' -size +1M -print -quit | grep -q .
done

echo "SDXL files are present. This is not an inference smoke test."
echo "Run scripts/verify_image_stack.sh, then submit a test image job on the GPU worker."
