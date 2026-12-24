#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/models/storyboard-instruct"
python -m pip install --user --upgrade "huggingface_hub[cli]"
mkdir -p "$DEST"
HF_BIN="$(command -v hf || true)"
if [[ -z "$HF_BIN" && -x "$HOME/.local/bin/hf" ]]; then HF_BIN="$HOME/.local/bin/hf"; fi
if [[ -z "$HF_BIN" ]]; then echo "hf CLI was not installed or is not on PATH" >&2; exit 1; fi
"$HF_BIN" download Qwen/Qwen2.5-1.5B-Instruct --local-dir "$DEST"
echo "Local storyboard model installed at: $DEST"
echo "Set SAZEHBAN_STORY_MODEL_PATH=/models/storyboard-instruct"
echo "Review the model card and Apache-2.0 license before production use."
