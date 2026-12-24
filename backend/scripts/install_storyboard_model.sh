#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/models/storyboard-instruct"
python -m pip install --user --upgrade "huggingface_hub[cli]"
mkdir -p "$DEST"
hf download Qwen/Qwen2.5-1.5B-Instruct --local-dir "$DEST"
echo "Local storyboard model installed at: $DEST"
echo "Set SAZEHBAN_STORY_MODEL_PATH=/models/storyboard-instruct"
echo "Review the model card and Apache-2.0 license before production use."
