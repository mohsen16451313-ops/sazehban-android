#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/models/tts"
mkdir -p "$DEST"

BASE="https://huggingface.co/rhasspy/piper-voices/resolve/7a6c333ec560f0e688371adc2fbb7bbe105028c6/fa/fa_IR/amir/medium"
MODEL="$DEST/fa_IR-amir-medium.onnx"

curl --fail --location --retry 3 "$BASE/fa_IR-amir-medium.onnx" -o "$MODEL"
curl --fail --location --retry 3 "$BASE/fa_IR-amir-medium.onnx.json" -o "$MODEL.json"

echo "Persian Piper voice installed at: $MODEL"
echo "Set SAZEHBAN_TTS_MODEL_PATH=/models/tts/fa_IR-amir-medium.onnx"
echo "Voice model license: MIT; retain the upstream model card and attribution."
