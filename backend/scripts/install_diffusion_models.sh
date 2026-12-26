#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/models"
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

echo "Ensure you have reviewed and accepted the model terms for both repositories."
echo "If access is gated, authenticate with: hf auth login"
"$HF_BIN" download stabilityai/stable-diffusion-xl-base-1.0 --local-dir "$DEST/sdxl"
"$HF_BIN" download stabilityai/stable-video-diffusion-img2vid-xt --local-dir "$DEST/stable-video-diffusion"

test -s "$DEST/sdxl/model_index.json"
test -s "$DEST/stable-video-diffusion/model_index.json"
echo "SDXL and Stable Video Diffusion weights are installed locally."
echo "Runtime inference is offline; model terms still apply to your deployment."
